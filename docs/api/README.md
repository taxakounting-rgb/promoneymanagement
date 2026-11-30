# API

The contract is [`shared/api-contracts/openapi.yaml`](../../shared/api-contracts/openapi.yaml) (OpenAPI 3.1).

| Surface | Base path | Status |
|---|---|---|
| PostgREST tables | `/rest/v1/{table}` | ✅ live once migrations are applied (RLS-protected) |
| RPCs | `/rest/v1/rpc/{name}` | ✅ `create_transfer`, `delete_transfer`, `record_debt_payment`, `generate_debt_schedule`, `cash_flow_summary`, `net_worth`, `fx_rate`, `sync_pull`, `create_household_invitation`, `accept_household_invitation`, `request_account_deletion`, `cancel_account_deletion` |
| Edge Functions | `/functions/v1/v1/{name}` | 📄 contract only — implemented from Phase 2 |

## Error codes
Errors are `{ code, message, field?, details? }`. Custom SQLSTATEs are raised by the database and passed through by PostgREST; Edge Functions use the same codes.

| Code | Meaning | Typical messages |
|---|---|---|
| PM401 | Not authenticated | `not_authenticated` |
| PM403 | Not allowed | `use_compound_operation_api`, `immutable_column`, `household_permission_denied`, `scope_not_accessible`, `invitation_email_mismatch` |
| PM404 | Not found / not yours | `account_not_found`, `debt_not_found`, `transfer_not_found`, `invitation_not_found` |
| PM409 | Conflict | `version_conflict`, `expense_has_refunds`, `last_admin_cannot_leave`, `account_currency_locked`, `debt_has_payments` |
| PM410 | Expired | `invitation_expired` |
| PM422 | Validation | `amount_precision_exceeded`, `category_kind_mismatch`, `refund_exceeds_original`, `refund_currency_mismatch`, `fx_account_amount_required`, `card_payment_target_not_card`, `payment_exceeds_outstanding`, `split_total_mismatch`, `withdrawal_exceeds_goal_balance` |
| PM429 | Rate limited (Edge Functions) | `rate_limited` + `Retry-After` |
| 42501 | RLS / privilege denied (PostgreSQL) | — |
| 23503 | Foreign-key violation, incl. cross-user references | — |

Clients map codes to localised messages (`messages/{en,ur}.json` → `errors.PM422.amount_precision_exceeded`). The API never returns stack traces or SQL text.
