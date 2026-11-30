# Financial Calculation Specification

**Status:** v1.0 — Phase 1 (for approval) · **Owner:** Finance engine · **Applies to:** SQL (`backend/supabase/migrations/*finance_engine.sql`), TypeScript reference (`shared/financial-specs/reference/`), Kotlin (`apps/android/core/finance`), Swift (`apps/ios/Core/Finance`).

This document is the single source of truth for every number ProMoney shows. When an implementation and this document disagree, the implementation is wrong. Every rule below has a test. Shared vectors live in `shared/financial-specs/vectors/*.json`, and every engine must reproduce them exactly.

| Section | SQL implementation | TS reference | Verified by |
|---|---|---|---|
| §2 Rounding | `private.div_round_half_even`, `private.round_half_even` | `decimal.ts` | `050_rounding_amortization.test.sql`, `reference.test.ts` |
| §3 Balances & cash flow | `account_balances`, `cash_flow_summary`, `net_worth` | — (server-computed) | `030_ledger_invariants.test.sql` |
| §4 Credit cards | `credit_card_summary`, `create_transfer(card_payment)` | — | `030_ledger_invariants.test.sql` |
| §6 Debts | `simple_interest_accrued`, `record_debt_payment` | `debts.ts` | `040_debts.test.sql`, `reference.test.ts` |
| §7 Amortisation / EMI | `private.amortization_schedule` | `amortization.ts` | `amortization.json` × both engines (`amortization-parity.mjs`) |
| §9 Health score | Edge Function (shares the TS module) | `health-score.ts` | `health-score.json` |

---

## 1. Number representation

| Layer | Type | Notes |
|---|---|---|
| PostgreSQL | `NUMERIC(19,4)` for every monetary column; `NUMERIC(24,10)` for FX rates; `NUMERIC(9,4)` for interest rates (percent) | Schema test `001_schema` fails if any money column is anything else, or if any `real`/`double`/`money` column exists. |
| TypeScript (web, Edge Functions) | `Dec` = `bigint` coefficient + scale (`decimal.ts`) | JSON money is parsed from the raw text, never through `Number`. |
| Kotlin | `java.math.BigDecimal`, `RoundingMode.HALF_EVEN` | Never `Double`/`Float` for amounts. |
| Swift | `Foundation.Decimal`, `NSDecimalNumber.RoundingMode.bankers` | Never `Double` for amounts. |
| Wire (API) | Decimal **string** (`"12345.67"`) | See OpenAPI `x-money-encoding`. |

Amounts are stored **positive**. The sign comes from the transaction `kind` (§3.1).

## 2. Precision and rounding

### 2.1 Currency precision
`currencies.minor_units` is the **ISO 4217** precision used for storage and calculation: PKR 2, USD 2, JPY 0, KWD 3, CLF 4. `currencies.display_decimals` is the default **display** precision from CLDR: PKR 0, USD 2, KWD 3.

> ⚠️ **Deviation from the brief (needs approval).** The brief says "PKR → 0 decimals". Pakistani bank, card and wallet statements do show paisa (e.g. `1,234.56`). Rounding user-entered PKR to whole rupees would make reconciliation against those statements impossible. We therefore **store and calculate PKR at 2 decimals** and **display 0 decimals by default**. The display shows the exact figure whenever the fractional part is non-zero, and the user setting `amount_display = always_minor_units` always shows paisa. See `docs/planning/open-decisions.md` D-01.

### 2.2 Input precision is validated, never silently rounded
An entered amount with more decimals than `minor_units` is **rejected** (`PM422 amount_precision_exceeded`). Silent rounding of user input is forbidden.

### 2.3 Rounding mode
Every **computed** monetary value (interest, EMI, FX conversion, allocations) is rounded **half-even (banker's)** to the currency's `minor_units`, exactly once, at the point the value becomes a stored or displayed amount.

### 2.4 Exact division
Division is the only inexact operation. It is always done as **integer quotient + remainder** (`div_round_half_even(num, den, places)`). The numerator and denominator are scaled to integers, `q = ⌊n·10^places / d⌋`, `r = remainder`. Round up if `2r > d`, or if `2r = d` and `q` is odd. Never compute a long decimal expansion and then round it: that can double-round on ties.

| Input | Result |
|---|---|
| 2.5 → 0 dp | 2 |
| 3.5 → 0 dp | 4 |
| −2.5 → 0 dp | −2 |
| 0.125 → 2 dp | 0.12 |
| 0.135 → 2 dp | 0.14 |
| 2 ÷ 3 → 2 dp | 0.67 |
| −1 ÷ 3 → 3 dp | −0.333 |

### 2.5 Summation
Sum stored (already rounded) amounts. Never re-round a sum. A converted total is the sum of **individually converted and rounded** components (§3.4). Reports therefore always add up to their line items.

## 3. Ledger

### 3.1 Single-ledger rule
Every money movement is **one row** in `transactions` against **one account**.

| kind | sign | Counts as income | Counts as expense | Typical source |
|---|---|---|---|---|
| `income` | + | ✅ | | salary, freelance, interest received |
| `expense` | − | | ✅ | purchases, bills, card interest/fees, loan interest |
| `refund` | + | | reduces expenses | refund of a specific `expense` (`refund_of_id`) |
| `transfer_out` / `transfer_in` | − / + | | | transfers, **credit-card payments**, savings moves |
| `adjustment_out` / `adjustment_in` | − / + | | | reconciliation differences |
| `debt_out` / `debt_in` | − / + | | | loan principal disbursed / repaid / collected |

`signed_amount` (generated column) = `+account_amount` for the "+" kinds and `−account_amount` otherwise.

### 3.2 Account balance
```
balance(account) = opening_balance + Σ signed_amount
   over transactions where status = 'posted' AND deleted_at IS NULL AND txn_date >= opening_date
```
* **Opening-date cutoff:** transactions dated before `opening_date` are history that the opening balance already contains. They don't change the balance, but they still count in cash-flow reports for their own period. Test: `030` "pre-opening rows".
* Liability accounts (credit cards, loans) have **negative** balances while money is owed.
* `pending` transactions never affect the balance (see §4.2).

### 3.3 Cash flow (period)
```
income        = Σ account_amount (kind = income)
expenses      = Σ account_amount (kind = expense)
refunds       = Σ account_amount (kind = refund)
net_expenses  = expenses − refunds
net_cash_flow = income − net_expenses
```
Posted, non-deleted rows with `txn_date` in `[from, to]`, grouped by **account currency**. Transfers, card payments, adjustments and debt principal are **excluded by construction**: they are different kinds.

### 3.4 Multi-currency
* A transaction stores the **original** `amount` + `currency_code` **and** the `account_amount` in the account's currency, plus the implied `fx_rate = account_amount / amount`. The original is never overwritten. Test: `030` "original amount and currency preserved".
* If the two currencies match, `account_amount = amount` (enforced).
* Reporting-currency conversion uses the **historical rate for the transaction or as-of date** (`fx_rate(from, to, date)`). Lookup order: direct pair, then inverse, then triangulation via USD. It uses the latest rate on or before that date and flags `is_stale` if the rate is more than 3 days older than the date.
* A component with **no known rate** is excluded from the total and listed in `missing_rates`. It is never guessed and never converted at 1:1.
* Converted value = `round_half_even(amount × rate, minor_units(reporting currency))` per component; totals are sums of those.

### 3.5 Net worth
```
net_worth(as_of, ccy) = Σ convert(balance_as_of(account))  for accounts with include_in_net_worth
                      + Σ convert(principal outstanding of active LENT debts)
                      − Σ convert(principal outstanding of active BORROWED debts)
assets = sum of positive converted components; liabilities = |sum of negative ones|
```
A loan tracked as a `loan` **account** must not also be tracked as a personal **debt** (the UI prevents linking both). Savings goals are earmarks and are **not** added (§8).

### 3.6 Refunds
* A refund references one `expense`, must be in the **original currency**, and the cumulative refunds can never exceed the original amount. The original is row-locked during the check, so concurrent refunds can't exceed it either.
* A refund inherits the original's category unless one is given. It reduces `net_expenses` and category spending **in the period of the refund's date**.
* An expense with live refunds can't be deleted until the refunds are deleted.

### 3.7 Splits
One payment split across categories, or across accounts, is several `expense` rows sharing a `split_group_id`. Splits between **people** are household `shared_expense_splits`, which must add up exactly to the shared expense (checked at commit).

### 3.8 Duplicate detection
`import_hash = sha256(account_id | txn_date | amount | currency | normalised description)`. A new transaction whose hash matches a live transaction, or one with the same account, amount and date within ±1 day, is flagged as a **possible duplicate**. The user must confirm before it is saved. Duplicates are never silently dropped.

## 4. Credit cards

### 4.1 Model
A card is an `accounts` row with `type = 'credit_card'`, plus a `credit_cards` row (limit, statement day, due days, APR, minimum-payment rule). `credit_card_transactions` is a **derived index** over ledger rows. It carries **no amounts**, so a card purchase exists exactly once.

| Event | Ledger rows | Effect |
|---|---|---|
| Purchase | 1 × `expense` on card | outstanding ↑, expenses ↑ (once) |
| Refund | 1 × `refund` on card | outstanding ↓, expenses ↓ |
| Interest / fee | 1 × `expense` on card (category *Card interest & fees* / *Bank fees*) | outstanding ↑, expenses ↑ |
| **Bill payment** | `create_transfer(purpose='card_payment')`: `transfer_out` on bank + `transfer_in` on card | bank ↓, outstanding ↓, **no expense** |
| Cash advance | `transfer_out` on card → `transfer_in` on cash | outstanding ↑, no expense (fees are separate expenses) |

### 4.2 Formulas
```
outstanding        = max(−balance(card account), 0)
                   = previous_outstanding + purchases + fees + interest − refunds − payments
credit_balance     = max(balance, 0)                       (overpayment)
pending_charges    = Σ account_amount of pending outflows on the card
available_credit   = credit_limit − outstanding − (pending_charges if include_pending_in_available)
utilisation_pct    = outstanding × 100 / credit_limit       (display only, 2 dp)
minimum_due        = max(min_payment_floor, round_he(closing_balance × min_payment_percent / 100)) capped at closing_balance
```
`available_credit` can be negative when the card is over its limit. It is shown as such, never clamped.

### 4.3 Statements
On the statement day, `card_statements` stores a **snapshot** computed from the ledger for `(period_start, statement_date]`: opening, purchases, cash advances, fees, interest, refunds, payments, closing balance, minimum due and EMI amount billed. A statement day of 29–31 clamps to the month end. `due_date = statement_date + payment_due_days`. `bank_reported_balance` (typed in by the user) drives reconciliation. Any difference becomes an `adjustment_*` row **only after user confirmation**.

### 4.4 EMI / installment plans on a card
* **Recognition rule (needs approval, D-04):** the **purchase principal is the expense, once, on the purchase date**. That's the single `expense` row the plan references. Markup is an expense **when each installment is billed** (category *Card interest & fees*). Paying the bill is a card payment as usual, so nothing is double-counted.
* The schedule comes from §7 (reducing balance or flat), anchored at `first_due_date`.
* `outstanding` includes the **unbilled EMI principal**, because the bank blocks it against the limit. The statement shows only the billed installment.
* **Early settlement:** remaining principal = Σ `principal_component` of unbilled installments; future markup is cancelled; any settlement fee is an `expense`. The plan becomes `settled_early`.

## 5. Budgets
```
spent(category budget, period) = Σ expenses − Σ refunds
     for the category AND its subcategories, posted, txn_date in period, in the budget currency
remaining   = limit + rollover_in − spent
utilisation = spent / (limit + rollover_in)          (display, 0 dp %)
rollover_in(next period) = max(remaining, 0)  if rollover_enabled, else 0
```
* Expenses in another currency are converted at the transaction-date rate (§3.4).
* Periods: weekly periods start on `user_settings.week_start`; monthly periods start on the anchor's day of the month (clamped); annual periods start on the anchor date; custom periods use explicit dates.
* Alerts fire once per threshold per period (50/80/100 % by default). `budget_history.alerts_sent` de-duplicates them.

## 6. Personal debts and loans

### 6.1 Accounting
| Event | Borrowed (I owe) | Lent (owed to me) |
|---|---|---|
| Money changes hands at start | `debt_in` on account | `debt_out` on account |
| Principal repaid / collected | `debt_out` | `debt_in` |
| Interest | `expense` · *Loan interest* | `income` · *Interest received* |
| Charges (late fees) | `expense` | `income` |

Principal movements are **never** income or expense. Test: `040` "collection is not income".

### 6.2 Outstanding
```
principal_outstanding = principal − Σ principal_portion
interest_outstanding  = max(interest_to_date − Σ interest_portion, 0)
charges_outstanding   = Σ debt_charges − Σ charges_portion
total_outstanding     = principal_outstanding + interest_outstanding + charges_outstanding
```

### 6.3 Interest methods
| Method | interest_to_date |
|---|---|
| `none` | 0 |
| `simple` | Actual/365 fixed accrual on **outstanding principal** between principal-changing events, with **one** half-even rounding at the end: `Σ bal_i × rate% × days_i / 36500` |
| `reducing_balance`, `flat` | Σ `interest_due` of schedule rows with `due_date ≤ as_of` (schedule from §7) |

Compounding loans without a schedule are not supported in v1. Model them as `reducing_balance` with a schedule (D-05).

Worked example (test `040`): 100,000 at 12 % simple from 2026-01-01. On 2026-04-11 (100 days) interest = 100000·12·100/36500 = 3287.67. A payment of 10,000 (interest first) splits into 3,287.67 interest and 6,712.33 principal. By 2026-07-20, accrued interest is (100000·12·100 + 93287.67·12·100)/36500 = 6,354.66.

### 6.4 Payment allocation
* `interest_first` (default): charges → interest → principal.
* `principal_first`: principal → interest → charges.
* An overpayment (amount > total outstanding) is rejected. Explicit portions must add up to the amount, and principal can't exceed principal outstanding.
* A debt becomes `settled` when every outstanding component reaches 0.

### 6.5 Payoff strategies (planner, labelled *Estimate*)
* **Snowball:** pay minimums on all debts, put the extra budget on the **smallest balance**.
* **Avalanche:** same, but put the extra on the **highest rate**.
* Simulated month by month with §6.3/§7 rules. Output: payoff order, debt-free month, and total interest under each strategy. The planner never posts transactions.

## 7. Amortisation (loans and EMI)
Inputs: principal `P`, annual rate `R` % (≤ 4 dp), `n` months, first due date `D₁`, currency precision `p`.

### 7.1 Reducing balance (EMI)
```
r   = R / 1200                                      (monthly rate, exact rational)
EMI = round_he( P·r·(1+r)^n / ((1+r)^n − 1), p )    (R = 0 → EMI = round_he(P/n, p))
for i in 1..n:
   interest_i  = round_he(balance × R / 1200, p)
   principal_i = (i = n) ? balance : min(EMI − interest_i, balance)
   balance    −= principal_i
```
**Exactness:** scale `R` to an integer `R4 = R·10⁴`. Then `(1+r)^n = (12·10⁶ + R4)^n / (12·10⁶)^n` and EMI is a single exact rational divided once with §2.4. Both engines compute exact integer powers. Floating-point `pow` is forbidden.

### 7.2 Flat markup
```
markup        = round_he(P × R × n / 1200, p)
markup_each   = round_he(markup / n, p);   principal_each = round_he(P / n, p)
installment_i = principal_each + markup_each, except the last, which takes the remaining principal and markup
```

### 7.3 Dates
`due_date_i = add_months_clamped(D₁, i−1)`, always computed **from the anchor**, never cumulatively (31 Jan → 28/29 Feb → 31 Mar). Impossible dates such as 2026-02-29 are rejected.

### 7.4 Invariants (asserted for every vector)
* Σ principal = P exactly; the final closing balance = 0.
* Every row: installment = interest + principal.
* SQL and TypeScript produce **identical rows**. Currently 13 vectors and 723 rows, covering PKR, JPY (0 dp), KWD (3 dp), 4-dp rates, 1 to 360 months, 0 % EMI and leap days.

Reference values: 120,000 at 12 % over 12 months gives an EMI of 10,661.85. 350,000 at 6.875 % over 360 months gives 2,299.25.

## 8. Savings and emergency fund
```
goal_balance  = opening_amount + Σ contributions − Σ withdrawals     (withdrawal may not exceed balance)
progress_pct  = goal_balance / target_amount
monthly_needed(as_of) = ceil_to_minor((target − balance) / months_remaining)   (labelled Estimate)
projected_completion  = as_of + ⌈(target − balance) / avg monthly contribution (last 3 months)⌉ months   (Estimate)
emergency_target = monthly_expense_basis × target_months
monthly_expense_basis = avg net_expenses of the last 3 or 6 full months, or the manual figure
```
Goals are **earmarks**. A contribution moves money only if it is linked to a real `transfer`, for example into a savings account. That's why goals never change net worth or cash flow on their own.

## 9. Financial Health Score (0–100)
Inputs are monthly averages over the **last 3 full months**; bills cover 6 months. Arithmetic is exact rational with one half-even rounding at the end.

| Component | Max | Full marks | Zero | Formula (clamped to 0–1) | Not measurable when |
|---|---|---|---|---|---|
| Savings rate | 25 | ≥ 20 % | ≤ 0 % | ((income − net expenses)/income) / 0.20 | no income and no expenses |
| Budget adherence | 20 | all within | none | within / evaluated (last closed period) | no budgets |
| Debt-to-income | 20 | ≤ 10 % | ≥ 50 % | (0.50 − DTI)/0.40, DTI = (loan repayments + card minimum dues)/income | no income and no debt |
| Emergency fund | 15 | ≥ target months | 0 | (balance / monthly expenses) / target months | no expenses |
| Credit utilisation | 10 | ≤ 30 % | ≥ 90 % | (0.90 − u)/0.60 | no cards |
| Bill consistency | 10 | 100 % on time | 0 % | on-time / due | no bills due |

`score = round_he(100 × earned / available)`, where `available` = the sum of the max points of measurable components. If `available < 50`, no score is shown ("not enough data yet"). Grades: ≥ 80 excellent, ≥ 60 good, ≥ 40 fair, otherwise needs attention. The UI always shows every component's points and inputs, so the score is fully transparent. Vectors: `vectors/health-score.json` (e.g. a household scoring 90; a 62.5 tie that rounds to 62).

> The brief fixes the weights; the thresholds (20 % savings, 10–50 % DTI, 30–90 % utilisation) are our proposal (D-06).

## 10. Forecasts and insights (always labelled *Estimate* or *Insight*)
* **Cash-flow forecast (30/60/90 days):** current balances of liquid accounts + scheduled `recurring_instances` (income and expense) + card due amounts + debt installments, day by day. A **warning** fires if any projected day's liquid balance is below 0, or below the user's threshold. It never includes guessed discretionary spending unless the user enables "include typical spending" (the 3-month average daily discretionary spend, clearly marked).
* **Unusual spending:** a category's month-to-date spending > 2 × its rolling 3-full-month average **and** above an absolute floor (default 5,000 PKR or the equivalent). A single transaction is unusual if its z-score is > 3 within its category over 90 days, with ≥ 10 samples.
* **Subscriptions:** price changes come from `subscription_price_history`; possible unknown subscriptions are ≥ 3 charges from one merchant at a stable interval (±3 days) and amount (±5 %).
* Insights are stored in `ai_insights` with `label ∈ {estimate, insight}`, are **never** rendered in balance positions, and carry the disclaimer from PRD §9.O.

## 11. Dates, periods and time zones
* `txn_date` is the **local booking date** chosen by the user (default: today in `profiles.timezone`). Period filters compare dates, never instants.
* "Today / this week / this month / last month / this year" are computed in the user's time zone. Weeks start on `user_settings.week_start`.
* Server jobs compute "today" per user from `profiles.timezone`.

## 12. Change control
Changing any formula here requires: (1) updating this document, (2) updating or adding vectors, (3) all four engines passing them, and (4) a CHANGELOG entry. Historical stored amounts are never recomputed retroactively. Derived figures (balances, reports) are always recomputed from the ledger.
