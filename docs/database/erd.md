# Database Entity-Relationship Diagrams

> **Generated** from the migrated database by `backend/database/scripts/gen-erd.py` — do not edit by hand.
> Every user-data table also has `created_at`, `updated_at`, `deleted_at` (soft delete) and `version` (optimistic locking); they are omitted below for readability. All foreign keys to user-owned rows are composite `(id, user_id)` keys, which makes cross-user references impossible.

**54 tables, 135 foreign-key relationships.** Profiles reference `auth.users` (Supabase Auth).

## Identity, devices & households

```mermaid
erDiagram
  profiles {
    uuid id PK
    text display_name
    text avatar_path
    char_2 country_code
    text phone
    char_3 default_currency FK
    text language
    text timezone
    timestamptz onboarding_completed_at
    text terms_accepted_version
    timestamptz terms_accepted_at
    boolean marketing_consent
    timestamptz marketing_consent_at
    timestamptz deletion_requested_at
    timestamptz deletion_scheduled_for
    timestamptz email_verified_at
  }
  user_settings {
    uuid id PK
    uuid user_id FK
    text theme
    boolean high_contrast
    char_3 reporting_currency FK
    smallint week_start
    text date_format
    text amount_display
    jsonb notification_prefs
    time_without_time_zone quiet_hours_start
    time_without_time_zone quiet_hours_end
    text payment_allocation
    ARRAY budget_alert_thresholds
    boolean auto_categorize
    boolean ai_insights_opt_in
  }
  user_devices {
    uuid id PK
    uuid user_id FK
    text platform
    text device_name
    text model
    text os_version
    text app_version
    integer app_build
    text locale
    text push_provider
    text push_token
    jsonb web_push_subscription
    timestamptz push_token_updated_at
    jsonb dashboard_layout
    timestamptz last_seen_at
    timestamptz revoked_at
  }
  user_sessions {
    uuid id PK
    uuid user_id FK
    uuid auth_session_id
    uuid device_id FK
    text ip_address
    text user_agent
    timestamptz last_active_at
    timestamptz revoked_at
    text revoked_reason
  }
  households {
    uuid id PK
    text name
    char_3 base_currency FK
    uuid created_by FK
  }
  household_members {
    uuid id PK
    uuid household_id FK
    uuid user_id FK
    household_role role
    text status
    text display_name
    uuid invited_by FK
    timestamptz joined_at
    timestamptz left_at
  }
  household_invitations {
    uuid id PK
    uuid household_id FK
    citext email
    household_role role
    text token_hash
    uuid invited_by FK
    text status
    timestamptz expires_at
    uuid accepted_by FK
    timestamptz accepted_at
  }
  shared_expenses {
    uuid id PK
    uuid household_id FK
    uuid created_by FK
    uuid paid_by FK
    text entry_type
    text description
    numeric_19_4 amount
    char_3 currency_code FK
    date expense_date
    text category_label
    text split_method
    uuid source_transaction_id FK
    text notes
  }
  shared_expense_splits {
    uuid id PK
    uuid household_id FK
    uuid shared_expense_id FK
    uuid user_id FK
    numeric_19_4 share_amount
    numeric_7_4 share_percent
    numeric_19_4 settled_amount
    timestamptz settled_at
  }
  shared_budgets {
    uuid id PK
    uuid household_id FK
    uuid created_by FK
    text name
    budget_period period
    date start_date
    date end_date
    char_3 currency_code FK
    numeric_19_4 limit_amount
    ARRAY category_labels
    boolean rollover_enabled
    ARRAY alert_thresholds
  }
  households ||--o{ household_invitations : "household_id"
  profiles ||--o{ household_invitations : "accepted_by"
  profiles ||--o{ household_invitations : "invited_by"
  households ||--o{ household_members : "household_id"
  profiles ||--o{ household_members : "invited_by"
  profiles ||--o{ household_members : "user_id"
  profiles ||--o{ households : "created_by"
  households ||--o{ shared_budgets : "household_id"
  profiles ||--o{ shared_budgets : "created_by"
  households ||--o{ shared_expense_splits : "household_id"
  profiles ||--o{ shared_expense_splits : "user_id"
  shared_expenses ||--o{ shared_expense_splits : "shared_expense_id"
  households ||--o{ shared_expenses : "household_id"
  profiles ||--o{ shared_expenses : "created_by"
  profiles ||--o{ shared_expenses : "paid_by"
  profiles ||--o{ user_devices : "user_id"
  profiles ||--o{ user_sessions : "user_id"
  user_devices ||--o{ user_sessions : "device_id"
  profiles ||--o{ user_settings : "user_id"
```

## Core ledger

```mermaid
erDiagram
  accounts {
    uuid id PK
    uuid user_id FK
    text name
    account_type type
    char_3 currency_code FK
    numeric_19_4 opening_balance
    date opening_date
    text institution_name
    char_4 account_last4
    boolean is_liability
    boolean include_in_net_worth
    text color
    text icon
    integer sort_order
    text notes
    timestamptz archived_at
  }
  categories {
    uuid id PK
    uuid user_id FK
    uuid parent_id FK
    category_kind kind
    text name
    text system_key
    boolean name_customized
    text icon
    text color
    integer sort_order
    timestamptz archived_at
  }
  merchants {
    uuid id PK
    uuid user_id FK
    text name
    text normalized_name
    ARRAY aliases
    uuid default_category_id FK
    uuid merged_into_id FK
    text website
    text notes
  }
  tags {
    uuid id PK
    uuid user_id FK
    text name
    text color
  }
  transactions {
    uuid id PK
    uuid user_id FK
    uuid account_id FK
    txn_kind kind
    txn_status status
    numeric_19_4 amount
    char_3 currency_code FK
    numeric_19_4 account_amount
    numeric_24_10 fx_rate
    numeric_19_4 signed_amount
    date txn_date
    timestamptz occurred_at
    text description
    text notes
    uuid category_id FK
    uuid merchant_id FK
    payment_method payment_method
    uuid transfer_id FK
    uuid refund_of_id FK
    uuid debt_id FK
    uuid debt_payment_id FK
    uuid split_group_id
    uuid recurring_rule_id FK
    txn_source source
    text import_hash
    text external_ref
    timestamptz reconciled_at
  }
  transaction_tags {
    uuid id PK
    uuid user_id FK
    uuid transaction_id FK
    uuid tag_id FK
  }
  transaction_attachments {
    uuid id PK
    uuid user_id FK
    uuid transaction_id FK
    text kind
    text storage_bucket
    text storage_path
    text mime_type
    integer size_bytes
    text sha256
    text ocr_status
    text ocr_engine
    jsonb ocr_result
    timestamptz ocr_confirmed_at
  }
  transfers {
    uuid id PK
    uuid user_id FK
    uuid from_account_id FK
    uuid to_account_id FK
    numeric_19_4 from_amount
    numeric_19_4 to_amount
    numeric_24_10 fx_rate
    numeric_19_4 fee_amount
    transfer_purpose purpose
    date transfer_date
    text description
    text notes
  }
  merchant_category_rules {
    uuid id PK
    uuid user_id FK
    text pattern
    text match_type
    uuid category_id FK
    text category_system_key
    integer priority
    text source
    integer hit_count
  }
  currencies {
    char_3 code PK
    text name
    text symbol
    smallint minor_units
    smallint display_decimals
    boolean is_active
    integer sort_order
  }
  exchange_rates {
    uuid id PK
    char_3 base_currency FK
    char_3 quote_currency FK
    numeric_24_10 rate
    date rate_date
    text source
    timestamptz fetched_at
  }
  currencies ||--o{ accounts : "currency_code"
  categories ||--o{ categories : "parent_id (self)"
  currencies ||--o{ exchange_rates : "base_currency"
  currencies ||--o{ exchange_rates : "quote_currency"
  categories ||--o{ merchant_category_rules : "category_id"
  categories ||--o{ merchants : "default_category_id"
  merchants ||--o{ merchants : "merged_into_id (self)"
  transactions ||--o{ transaction_attachments : "transaction_id"
  tags ||--o{ transaction_tags : "tag_id"
  transactions ||--o{ transaction_tags : "transaction_id"
  accounts ||--o{ transactions : "account_id"
  categories ||--o{ transactions : "category_id"
  currencies ||--o{ transactions : "currency_code"
  merchants ||--o{ transactions : "merchant_id"
  transactions ||--o{ transactions : "refund_of_id (self)"
  transfers ||--o{ transactions : "transfer_id"
  accounts ||--o{ transfers : "from_account_id"
  accounts ||--o{ transfers : "to_account_id"
```

## Credit cards & EMI

```mermaid
erDiagram
  accounts {
    uuid id PK
    uuid user_id FK
    text name
    account_type type
    char_3 currency_code FK
    numeric_19_4 opening_balance
    date opening_date
    text institution_name
    char_4 account_last4
    boolean is_liability
    boolean include_in_net_worth
    text color
    text icon
    integer sort_order
    text notes
    timestamptz archived_at
  }
  transactions {
    uuid id PK
    uuid user_id FK
    uuid account_id FK
    txn_kind kind
    txn_status status
    numeric_19_4 amount
    char_3 currency_code FK
    numeric_19_4 account_amount
    numeric_24_10 fx_rate
    numeric_19_4 signed_amount
    date txn_date
    timestamptz occurred_at
    text description
    text notes
    uuid category_id FK
    uuid merchant_id FK
    payment_method payment_method
    uuid transfer_id FK
    uuid refund_of_id FK
    uuid debt_id FK
    uuid debt_payment_id FK
    uuid split_group_id
    uuid recurring_rule_id FK
    txn_source source
    text import_hash
    text external_ref
    timestamptz reconciled_at
  }
  credit_cards {
    uuid id PK
    uuid user_id FK
    uuid account_id FK
    text bank_name
    text card_name
    text network
    char_4 last4
    numeric_19_4 credit_limit
    numeric_19_4 cash_advance_limit
    smallint statement_day
    smallint payment_due_days
    numeric_7_4 min_payment_percent
    numeric_19_4 min_payment_floor
    numeric_9_4 interest_rate_apr
    numeric_19_4 late_payment_fee
    numeric_19_4 annual_fee
    smallint annual_fee_month
    boolean include_pending_in_available
  }
  credit_card_transactions {
    uuid id PK
    uuid user_id FK
    uuid card_id FK
    uuid transaction_id FK
    text entry_type
    date posted_date
    uuid statement_id FK
    uuid installment_plan_id FK
  }
  card_statements {
    uuid id PK
    uuid user_id FK
    uuid card_id FK
    date period_start
    date statement_date
    date due_date
    numeric_19_4 opening_balance
    numeric_19_4 purchases
    numeric_19_4 cash_advances
    numeric_19_4 fees
    numeric_19_4 interest
    numeric_19_4 refunds_credits
    numeric_19_4 payments
    numeric_19_4 emi_billed
    numeric_19_4 closing_balance
    numeric_19_4 minimum_due
    numeric_19_4 bank_reported_balance
    text status
    numeric_19_4 paid_amount
    timestamptz paid_at
  }
  card_installment_plans {
    uuid id PK
    uuid user_id FK
    uuid card_id FK
    uuid purchase_transaction_id FK
    numeric_19_4 principal
    text rate_method
    numeric_9_4 annual_rate
    smallint tenure_months
    numeric_19_4 monthly_installment
    numeric_19_4 total_markup
    numeric_19_4 processing_fee
    date first_due_date
    text status
    timestamptz settled_at
    numeric_19_4 settlement_amount
  }
  card_installments {
    uuid id PK
    uuid user_id FK
    uuid plan_id FK
    smallint seq_no
    date due_date
    numeric_19_4 principal_component
    numeric_19_4 markup_component
    numeric_19_4 amount
    text status
    uuid statement_id FK
    uuid markup_transaction_id FK
  }
  credit_cards ||--o{ card_installment_plans : "card_id"
  transactions ||--o{ card_installment_plans : "purchase_transaction_id"
  card_installment_plans ||--o{ card_installments : "plan_id"
  card_statements ||--o{ card_installments : "statement_id"
  transactions ||--o{ card_installments : "markup_transaction_id"
  credit_cards ||--o{ card_statements : "card_id"
  card_installment_plans ||--o{ credit_card_transactions : "installment_plan_id"
  card_statements ||--o{ credit_card_transactions : "statement_id"
  credit_cards ||--o{ credit_card_transactions : "card_id"
  transactions ||--o{ credit_card_transactions : "transaction_id"
  accounts ||--o{ credit_cards : "account_id"
  accounts ||--o{ transactions : "account_id"
  transactions ||--o{ transactions : "refund_of_id (self)"
```

## Debts, savings & budgets

```mermaid
erDiagram
  accounts {
    uuid id PK
    uuid user_id FK
    text name
    account_type type
    char_3 currency_code FK
    numeric_19_4 opening_balance
    date opening_date
    text institution_name
    char_4 account_last4
    boolean is_liability
    boolean include_in_net_worth
    text color
    text icon
    integer sort_order
    text notes
    timestamptz archived_at
  }
  transactions {
    uuid id PK
    uuid user_id FK
    uuid account_id FK
    txn_kind kind
    txn_status status
    numeric_19_4 amount
    char_3 currency_code FK
    numeric_19_4 account_amount
    numeric_24_10 fx_rate
    numeric_19_4 signed_amount
    date txn_date
    timestamptz occurred_at
    text description
    text notes
    uuid category_id FK
    uuid merchant_id FK
    payment_method payment_method
    uuid transfer_id FK
    uuid refund_of_id FK
    uuid debt_id FK
    uuid debt_payment_id FK
    uuid split_group_id
    uuid recurring_rule_id FK
    txn_source source
    text import_hash
    text external_ref
    timestamptz reconciled_at
  }
  debts {
    uuid id PK
    uuid user_id FK
    text direction
    text debt_type
    text counterparty_name
    text counterparty_phone
    text counterparty_email
    char_3 currency_code FK
    numeric_19_4 principal
    date start_date
    date due_date
    text interest_method
    numeric_9_4 annual_rate
    smallint tenure_months
    date first_due_date
    text allocation_order
    uuid linked_account_id FK
    text status
    timestamptz settled_at
    text notes
  }
  debt_schedule {
    uuid id PK
    uuid user_id FK
    uuid debt_id FK
    smallint seq_no
    date due_date
    numeric_19_4 principal_due
    numeric_19_4 interest_due
    numeric_19_4 total_due
    text status
  }
  debt_payments {
    uuid id PK
    uuid user_id FK
    uuid debt_id FK
    date payment_date
    numeric_19_4 amount
    numeric_19_4 principal_portion
    numeric_19_4 interest_portion
    numeric_19_4 charges_portion
    uuid account_id FK
    boolean is_early_settlement
    text notes
  }
  debt_charges {
    uuid id PK
    uuid user_id FK
    uuid debt_id FK
    date charge_date
    numeric_19_4 amount
    text description
  }
  transfers {
    uuid id PK
    uuid user_id FK
    uuid from_account_id FK
    uuid to_account_id FK
    numeric_19_4 from_amount
    numeric_19_4 to_amount
    numeric_24_10 fx_rate
    numeric_19_4 fee_amount
    transfer_purpose purpose
    date transfer_date
    text description
    text notes
  }
  savings_goals {
    uuid id PK
    uuid user_id FK
    text name
    text goal_type
    char_3 currency_code FK
    numeric_19_4 target_amount
    numeric_19_4 opening_amount
    date target_date
    numeric_19_4 monthly_target
    uuid linked_account_id FK
    smallint priority
    text icon
    text color
    text status
    timestamptz achieved_at
  }
  savings_contributions {
    uuid id PK
    uuid user_id FK
    uuid goal_id FK
    text kind
    numeric_19_4 amount
    date contribution_date
    uuid transfer_id FK
    text notes
  }
  emergency_funds {
    uuid id PK
    uuid user_id FK
    uuid savings_goal_id FK
    numeric_4_1 target_months
    text expense_basis
    numeric_19_4 manual_monthly_expense
  }
  budgets {
    uuid id PK
    uuid user_id FK
    text name
    budget_period period
    date start_date
    date end_date
    char_3 currency_code FK
    numeric_19_4 total_limit
    boolean rollover_enabled
    ARRAY alert_thresholds
    boolean is_template
    text status
  }
  budget_categories {
    uuid id PK
    uuid user_id FK
    uuid budget_id FK
    uuid category_id FK
    numeric_19_4 limit_amount
  }
  budget_history {
    uuid id PK
    uuid user_id FK
    uuid budget_id FK
    uuid category_id FK
    date period_start
    date period_end
    numeric_19_4 limit_amount
    numeric_19_4 rollover_in
    numeric_19_4 actual_spent
    ARRAY alerts_sent
    timestamptz closed_at
  }
  categories {
    uuid id PK
    uuid user_id FK
    uuid parent_id FK
    category_kind kind
    text name
    text system_key
    boolean name_customized
    text icon
    text color
    integer sort_order
    timestamptz archived_at
  }
  budgets ||--o{ budget_categories : "budget_id"
  categories ||--o{ budget_categories : "category_id"
  budgets ||--o{ budget_history : "budget_id"
  categories ||--o{ budget_history : "category_id"
  categories ||--o{ categories : "parent_id (self)"
  debts ||--o{ debt_charges : "debt_id"
  accounts ||--o{ debt_payments : "account_id"
  debts ||--o{ debt_payments : "debt_id"
  debts ||--o{ debt_schedule : "debt_id"
  accounts ||--o{ debts : "linked_account_id"
  savings_goals ||--o{ emergency_funds : "savings_goal_id"
  savings_goals ||--o{ savings_contributions : "goal_id"
  transfers ||--o{ savings_contributions : "transfer_id"
  accounts ||--o{ savings_goals : "linked_account_id"
  accounts ||--o{ transactions : "account_id"
  categories ||--o{ transactions : "category_id"
  debt_payments ||--o{ transactions : "debt_payment_id"
  debts ||--o{ transactions : "debt_id"
  transactions ||--o{ transactions : "refund_of_id (self)"
  transfers ||--o{ transactions : "transfer_id"
  accounts ||--o{ transfers : "from_account_id"
  accounts ||--o{ transfers : "to_account_id"
```

## Recurring, bills, subscriptions & notifications

```mermaid
erDiagram
  recurring_rules {
    uuid id PK
    uuid user_id FK
    text name
    text rule_type
    recurring_frequency frequency
    smallint interval_count
    text interval_unit
    smallint day_of_month
    smallint weekday
    date start_date
    date end_date
    integer max_occurrences
    text timezone
    boolean auto_post
    txn_kind kind
    uuid account_id FK
    numeric_19_4 amount
    char_3 currency_code FK
    uuid category_id FK
    uuid merchant_id FK
    text description
    payment_method payment_method
    text status
    date paused_until
    date next_occurrence
    date last_generated
  }
  recurring_instances {
    uuid id PK
    uuid user_id FK
    uuid rule_id FK
    date scheduled_date
    text status
    numeric_19_4 amount
    uuid transaction_id FK
    boolean is_exception
    text notes
  }
  transactions {
    uuid id PK
    uuid user_id FK
    uuid account_id FK
    txn_kind kind
    txn_status status
    numeric_19_4 amount
    char_3 currency_code FK
    numeric_19_4 account_amount
    numeric_24_10 fx_rate
    numeric_19_4 signed_amount
    date txn_date
    timestamptz occurred_at
    text description
    text notes
    uuid category_id FK
    uuid merchant_id FK
    payment_method payment_method
    uuid transfer_id FK
    uuid refund_of_id FK
    uuid debt_id FK
    uuid debt_payment_id FK
    uuid split_group_id
    uuid recurring_rule_id FK
    txn_source source
    text import_hash
    text external_ref
    timestamptz reconciled_at
  }
  bills {
    uuid id PK
    uuid user_id FK
    text name
    text bill_type
    uuid merchant_id FK
    text consumer_ref
    numeric_19_4 expected_amount
    char_3 currency_code FK
    uuid account_id FK
    uuid category_id FK
    uuid recurring_rule_id FK
    ARRAY reminder_days
    text status
    text notes
  }
  subscriptions {
    uuid id PK
    uuid user_id FK
    text name
    text service_category
    uuid merchant_id FK
    numeric_19_4 amount
    char_3 currency_code FK
    uuid account_id FK
    uuid category_id FK
    uuid recurring_rule_id FK
    date trial_ends_on
    ARRAY reminder_days
    text status
    timestamptz cancelled_at
    text website
  }
  subscription_price_history {
    uuid id PK
    uuid user_id FK
    uuid subscription_id FK
    date effective_date
    numeric_19_4 old_amount
    numeric_19_4 new_amount
    char_3 currency_code FK
    text source
  }
  reminders {
    uuid id PK
    uuid user_id FK
    text source_type
    uuid source_id
    text title
    text body
    timestamptz remind_at
    uuid recurring_rule_id FK
    ARRAY channels
    text deep_link
    text status
    timestamptz snoozed_until
    timestamptz sent_at
  }
  notification_log {
    uuid id PK
    uuid user_id FK
    uuid device_id
    uuid reminder_id FK
    text notification_type
    text channel
    text title
    text body
    text deep_link
    jsonb data
    text status
    text provider_message_id
    text error
    timestamptz sent_at
    timestamptz read_at
  }
  accounts {
    uuid id PK
    uuid user_id FK
    text name
    account_type type
    char_3 currency_code FK
    numeric_19_4 opening_balance
    date opening_date
    text institution_name
    char_4 account_last4
    boolean is_liability
    boolean include_in_net_worth
    text color
    text icon
    integer sort_order
    text notes
    timestamptz archived_at
  }
  categories {
    uuid id PK
    uuid user_id FK
    uuid parent_id FK
    category_kind kind
    text name
    text system_key
    boolean name_customized
    text icon
    text color
    integer sort_order
    timestamptz archived_at
  }
  merchants {
    uuid id PK
    uuid user_id FK
    text name
    text normalized_name
    ARRAY aliases
    uuid default_category_id FK
    uuid merged_into_id FK
    text website
    text notes
  }
  accounts ||--o{ bills : "account_id"
  categories ||--o{ bills : "category_id"
  merchants ||--o{ bills : "merchant_id"
  recurring_rules ||--o{ bills : "recurring_rule_id"
  categories ||--o{ categories : "parent_id (self)"
  categories ||--o{ merchants : "default_category_id"
  merchants ||--o{ merchants : "merged_into_id (self)"
  reminders ||--o{ notification_log : "reminder_id"
  recurring_rules ||--o{ recurring_instances : "rule_id"
  transactions ||--o{ recurring_instances : "transaction_id"
  accounts ||--o{ recurring_rules : "account_id"
  categories ||--o{ recurring_rules : "category_id"
  merchants ||--o{ recurring_rules : "merchant_id"
  recurring_rules ||--o{ reminders : "recurring_rule_id"
  subscriptions ||--o{ subscription_price_history : "subscription_id"
  accounts ||--o{ subscriptions : "account_id"
  categories ||--o{ subscriptions : "category_id"
  merchants ||--o{ subscriptions : "merchant_id"
  recurring_rules ||--o{ subscriptions : "recurring_rule_id"
  accounts ||--o{ transactions : "account_id"
  categories ||--o{ transactions : "category_id"
  merchants ||--o{ transactions : "merchant_id"
  recurring_rules ||--o{ transactions : "recurring_rule_id"
  transactions ||--o{ transactions : "refund_of_id (self)"
```

## Platform: sync, audit, exports, AI, webhooks

```mermaid
erDiagram
  profiles {
    uuid id PK
    text display_name
    text avatar_path
    char_2 country_code
    text phone
    char_3 default_currency FK
    text language
    text timezone
    timestamptz onboarding_completed_at
    text terms_accepted_version
    timestamptz terms_accepted_at
    boolean marketing_consent
    timestamptz marketing_consent_at
    timestamptz deletion_requested_at
    timestamptz deletion_scheduled_for
    timestamptz email_verified_at
  }
  user_devices {
    uuid id PK
    uuid user_id FK
    text platform
    text device_name
    text model
    text os_version
    text app_version
    integer app_build
    text locale
    text push_provider
    text push_token
    jsonb web_push_subscription
    timestamptz push_token_updated_at
    jsonb dashboard_layout
    timestamptz last_seen_at
    timestamptz revoked_at
  }
  sync_changes {
    text table_name PK
    uuid row_id PK
    uuid scope_id
    bigint seq
    timestamptz changed_at
  }
  sync_queue {
    uuid id PK
    uuid user_id FK
    uuid device_id
    uuid idempotency_key
    text operation
    text request_hash
    text status
    jsonb response
  }
  sync_metadata {
    uuid id PK
    uuid user_id FK
    uuid device_id FK
    bigint last_pull_seq
    timestamptz last_pull_at
    timestamptz last_push_at
    timestamptz last_full_resync_at
    integer pending_ops
    text last_error
    integer client_schema
  }
  sync_conflicts {
    uuid id PK
    uuid user_id FK
    uuid device_id
    text table_name
    uuid row_id
    integer base_version
    integer server_version
    jsonb client_payload
    jsonb server_payload
    ARRAY conflicting_fields
    text reason
    text resolution
    timestamptz resolved_at
  }
  audit_logs {
    uuid id PK
    uuid user_id
    uuid actor_id
    text actor_role
    text action
    text table_name
    uuid record_id
    jsonb old_data
    jsonb new_data
    ARRAY changed_fields
    text ip_address
    text user_agent
  }
  user_data_exports {
    uuid id PK
    uuid user_id FK
    text export_type
    text format
    jsonb params
    text status
    text storage_path
    bigint file_size
    text sha256
    timestamptz started_at
    timestamptz completed_at
    timestamptz expires_at
    text error
  }
  documents {
    uuid id PK
    uuid user_id FK
    text title
    text doc_type
    text storage_bucket
    text storage_path
    text mime_type
    integer size_bytes
    text sha256
    ARRAY tags
    date issued_on
    date expires_on
    text linked_entity_type
    uuid linked_entity_id
    text notes
  }
  ai_insights {
    uuid id PK
    uuid user_id FK
    text insight_type
    text label
    text severity
    date period_start
    date period_end
    text title
    text body
    jsonb data
    text generator
    text model
    text input_hash
    timestamptz generated_at
    timestamptz expires_at
    timestamptz dismissed_at
    text feedback
  }
  webhooks {
    uuid id PK
    uuid user_id FK
    text url
    text description
    ARRAY events
    uuid secret_vault_id
    boolean active
    integer consecutive_failures
    text disabled_reason
    timestamptz last_success_at
  }
  webhook_deliveries {
    uuid id PK
    uuid user_id FK
    uuid webhook_id FK
    uuid event_id
    text event_type
    jsonb payload
    smallint attempt
    text status
    integer response_status
    integer duration_ms
    text error
    timestamptz next_attempt_at
    timestamptz delivered_at
  }
  app_config {
    text platform PK
    text min_supported_version
    text latest_version
    text update_message
    text store_url
  }
  profiles ||--o{ ai_insights : "user_id"
  profiles ||--o{ documents : "user_id"
  profiles ||--o{ sync_conflicts : "user_id"
  profiles ||--o{ sync_metadata : "user_id"
  user_devices ||--o{ sync_metadata : "device_id"
  profiles ||--o{ sync_queue : "user_id"
  profiles ||--o{ user_data_exports : "user_id"
  profiles ||--o{ user_devices : "user_id"
  profiles ||--o{ webhook_deliveries : "user_id"
  webhooks ||--o{ webhook_deliveries : "webhook_id"
  profiles ||--o{ webhooks : "user_id"
```

