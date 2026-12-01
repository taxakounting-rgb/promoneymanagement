# API (overview)

The contract is **[`shared/api-contracts/openapi.yaml`](../shared/api-contracts/openapi.yaml)** (OpenAPI 3.1, validated with Redocly). Detailed notes: [api/README.md](api/README.md).

| Surface | Path | Auth | Status |
|---|---|---|---|
| Table CRUD | `/rest/v1/{table}` | user JWT + RLS | live (schema) |
| Atomic finance RPCs | `/rest/v1/rpc/create_transfer`, `delete_transfer`, `record_debt_payment`, `generate_debt_schedule`, `cash_flow_summary`, `net_worth`, `fx_rate`, `sync_pull` | user JWT | live + pgTAP-tested |
| Onboarding (v3) | `/rest/v1/rpc/complete_onboarding`, `/rest/v1/rpc/mark_email_verified` | user JWT | live + pgTAP-tested |
| Household & privacy | `create_household_invitation`, `accept_household_invitation`, `request_account_deletion`, `cancel_account_deletion` | user JWT | live |
| Client Edge Functions | `/functions/v1/v1/devices/register`, `sessions`, `security/pin-lockout`, `household-invite`, `receipts/ocr`, `imports/csv`, `reports/{report}`, `generate-pdf`, `generate-excel`, `insights/generate`, `webhooks`, `app-config` | user JWT | contract only |
| Server jobs (v3) | `/functions/v1/v1/currency-refresh`, `send-notification`, `send-email`, `ai-insights`, `process-webhook` | service role (pg_cron) | contract only |

Rules every endpoint follows:
* **Money on the wire is a decimal string**, never a JSON number.
* Errors are `{ code, message }` with stable machine codes (e.g. `PM409 version_conflict`, `amount_precision_exceeded`). No stack traces.
* Edge Functions verify the JWT themselves and apply the per-user limit of 100 requests/minute (D-10).
* Versioned paths (`/v1/...`), with `Deprecation`/`Sunset` headers before anything is removed.
