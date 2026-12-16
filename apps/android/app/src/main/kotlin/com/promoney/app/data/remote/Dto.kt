package com.promoney.app.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Row shapes of the Supabase tables/views the app reads. Dates are ISO strings
// ("yyyy-MM-dd"), timestamps ISO-8601 strings, money is Dec (exact BigDecimal).

@Serializable data class ProfileDto(
    val id: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("default_currency") val defaultCurrency: String = "PKR",
    @SerialName("country_code") val countryCode: String = "PK",
    val timezone: String = "Asia/Karachi",
    @SerialName("onboarding_completed_at") val onboardingCompletedAt: String? = null,
    @SerialName("email_verified_at") val emailVerifiedAt: String? = null,
    @SerialName("deletion_scheduled_for") val deletionScheduledFor: String? = null,
    val version: Int = 1,
)

@Serializable data class SettingsDto(
    val id: String,
    val theme: String = "dark",
    @SerialName("reporting_currency") val reportingCurrency: String = "PKR",
    @SerialName("week_start") val weekStart: Int = 1,
    @SerialName("amount_display") val amountDisplay: String = "currency_default",
    @SerialName("quiet_hours_start") val quietHoursStart: String? = null,
    @SerialName("quiet_hours_end") val quietHoursEnd: String? = null,
    @SerialName("budget_alert_thresholds") val budgetAlertThresholds: List<Int> = listOf(50, 80, 100),
    @SerialName("auto_categorize") val autoCategorize: Boolean = true,
    @SerialName("ai_insights_opt_in") val aiInsightsOptIn: Boolean = false,
    @SerialName("notification_prefs") val notificationPrefs: kotlinx.serialization.json.JsonObject? = null,
    val version: Int = 1,
)

@Serializable data class CurrencyDto(
    val code: String,
    val name: String? = null,
    @SerialName("minor_units") val minorUnits: Int,
    @SerialName("display_decimals") val displayDecimals: Int? = null,
    val symbol: String? = null,
)

@Serializable data class AccountDto(
    val id: String,
    val name: String,
    val type: String,
    @SerialName("currency_code") val currencyCode: String,
    @SerialName("opening_balance") val openingBalance: Dec,
    @SerialName("opening_date") val openingDate: String,
    @SerialName("institution_name") val institutionName: String? = null,
    @SerialName("account_last4") val last4: String? = null,
    @SerialName("is_liability") val isLiability: Boolean = false,
    @SerialName("include_in_net_worth") val includeInNetWorth: Boolean = true,
    val notes: String? = null,
    @SerialName("archived_at") val archivedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class AccountBalanceDto(
    @SerialName("account_id") val accountId: String,
    val name: String,
    val type: String,
    @SerialName("currency_code") val currencyCode: String,
    @SerialName("is_liability") val isLiability: Boolean,
    @SerialName("include_in_net_worth") val includeInNetWorth: Boolean = true,
    @SerialName("archived_at") val archivedAt: String? = null,
    val balance: Dec,
    @SerialName("pending_outflows") val pendingOutflows: Dec? = null,
    @SerialName("last_txn_date") val lastTxnDate: String? = null,
)

@Serializable data class CategoryDto(
    val id: String,
    @SerialName("parent_id") val parentId: String? = null,
    val kind: String,
    val name: String,
    val icon: String? = null,
    val color: String? = null,
    @SerialName("sort_order") val sortOrder: Int = 0,
    @SerialName("archived_at") val archivedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class TransactionDto(
    val id: String,
    @SerialName("account_id") val accountId: String,
    val kind: String,
    val status: String = "posted",
    val amount: Dec,
    @SerialName("currency_code") val currencyCode: String,
    @SerialName("account_amount") val accountAmount: Dec? = null,
    @SerialName("txn_date") val txnDate: String,
    val description: String? = null,
    val notes: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
    @SerialName("payment_method") val paymentMethod: String? = null,
    @SerialName("transfer_id") val transferId: String? = null,
    @SerialName("refund_of_id") val refundOfId: String? = null,
    @SerialName("debt_id") val debtId: String? = null,
    @SerialName("recurring_rule_id") val recurringRuleId: String? = null,
    val source: String? = null,
    @SerialName("reconciled_at") val reconciledAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val version: Int = 1,
)

@Serializable data class CashFlowDto(
    @SerialName("currency_code") val currencyCode: String,
    val income: Dec, val expenses: Dec, val refunds: Dec,
    @SerialName("net_expenses") val netExpenses: Dec,
    @SerialName("net_cash_flow") val netCashFlow: Dec,
)

@Serializable data class NetWorthDto(
    val assets: Dec, val liabilities: Dec,
    @SerialName("net_worth") val netWorth: Dec,
    @SerialName("missing_rates") val missingRates: List<String>? = null,
    @SerialName("stale_rates") val staleRates: Boolean = false,
)

@Serializable data class BudgetDto(
    val id: String, val name: String, val period: String = "monthly",
    @SerialName("start_date") val startDate: String,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("currency_code") val currencyCode: String,
    @SerialName("total_limit") val totalLimit: Dec? = null,
    @SerialName("rollover_enabled") val rolloverEnabled: Boolean = false,
    @SerialName("alert_thresholds") val alertThresholds: List<Int> = listOf(50, 80, 100),
    val status: String = "active",
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class BudgetCategoryDto(
    val id: String,
    @SerialName("budget_id") val budgetId: String,
    @SerialName("category_id") val categoryId: String,
    @SerialName("limit_amount") val limitAmount: Dec,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class CreditCardDto(
    val id: String,
    @SerialName("account_id") val accountId: String,
    @SerialName("bank_name") val bankName: String,
    @SerialName("card_name") val cardName: String? = null,
    val network: String? = null,
    val last4: String? = null,
    @SerialName("credit_limit") val creditLimit: Dec,
    @SerialName("statement_day") val statementDay: Int,
    @SerialName("payment_due_days") val paymentDueDays: Int? = null,
    @SerialName("min_payment_percent") val minPaymentPercent: Dec? = null,
    @SerialName("min_payment_floor") val minPaymentFloor: Dec? = null,
    @SerialName("interest_rate_apr") val interestRateApr: Dec? = null,
    @SerialName("late_payment_fee") val latePaymentFee: Dec? = null,
    @SerialName("annual_fee") val annualFee: Dec? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class CardSummaryDto(
    @SerialName("card_id") val cardId: String,
    @SerialName("account_id") val accountId: String,
    @SerialName("bank_name") val bankName: String,
    @SerialName("card_name") val cardName: String? = null,
    val last4: String? = null,
    @SerialName("currency_code") val currencyCode: String,
    @SerialName("credit_limit") val creditLimit: Dec,
    val outstanding: Dec,
    @SerialName("credit_balance") val creditBalance: Dec? = null,
    @SerialName("pending_charges") val pendingCharges: Dec? = null,
    @SerialName("available_credit") val availableCredit: Dec,
    @SerialName("utilization_pct") val utilizationPct: Dec? = null,
)

@Serializable data class CardStatementDto(
    val id: String,
    @SerialName("card_id") val cardId: String,
    @SerialName("period_start") val periodStart: String,
    @SerialName("statement_date") val statementDate: String,
    @SerialName("due_date") val dueDate: String,
    @SerialName("opening_balance") val openingBalance: Dec? = null,
    val purchases: Dec? = null,
    val fees: Dec? = null,
    val interest: Dec? = null,
    @SerialName("refunds_credits") val refundsCredits: Dec? = null,
    val payments: Dec? = null,
    @SerialName("emi_billed") val emiBilled: Dec? = null,
    @SerialName("closing_balance") val closingBalance: Dec? = null,
    @SerialName("minimum_due") val minimumDue: Dec? = null,
    val status: String = "open",
    @SerialName("paid_amount") val paidAmount: Dec? = null,
    val version: Int = 1,
)

@Serializable data class InstallmentPlanDto(
    val id: String,
    @SerialName("card_id") val cardId: String,
    @SerialName("purchase_transaction_id") val purchaseTransactionId: String,
    val principal: Dec,
    @SerialName("rate_method") val rateMethod: String = "reducing_balance",
    @SerialName("annual_rate") val annualRate: Dec? = null,
    @SerialName("tenure_months") val tenureMonths: Int,
    @SerialName("monthly_installment") val monthlyInstallment: Dec,
    @SerialName("total_markup") val totalMarkup: Dec? = null,
    @SerialName("processing_fee") val processingFee: Dec? = null,
    @SerialName("first_due_date") val firstDueDate: String,
    val status: String = "active",
    @SerialName("settlement_amount") val settlementAmount: Dec? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class InstallmentDto(
    val id: String,
    @SerialName("plan_id") val planId: String,
    @SerialName("seq_no") val seqNo: Int,
    @SerialName("due_date") val dueDate: String,
    @SerialName("principal_component") val principalComponent: Dec,
    @SerialName("markup_component") val markupComponent: Dec,
    val amount: Dec? = null,
    val status: String = "scheduled",
    val version: Int = 1,
)

@Serializable data class DebtDto(
    val id: String,
    val direction: String,
    @SerialName("debt_type") val debtType: String? = null,
    @SerialName("counterparty_name") val counterpartyName: String,
    @SerialName("counterparty_email") val counterpartyEmail: String? = null,
    @SerialName("currency_code") val currencyCode: String,
    val principal: Dec,
    @SerialName("start_date") val startDate: String,
    @SerialName("due_date") val dueDate: String? = null,
    @SerialName("interest_method") val interestMethod: String = "none",
    @SerialName("annual_rate") val annualRate: Dec? = null,
    @SerialName("tenure_months") val tenureMonths: Int? = null,
    @SerialName("first_due_date") val firstDueDate: String? = null,
    @SerialName("allocation_order") val allocationOrder: String = "interest_first",
    @SerialName("linked_account_id") val linkedAccountId: String? = null,
    val status: String = "active",
    val notes: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class DebtBalanceDto(
    @SerialName("debt_id") val debtId: String,
    val direction: String,
    @SerialName("counterparty_name") val counterpartyName: String,
    @SerialName("currency_code") val currencyCode: String,
    val principal: Dec,
    @SerialName("principal_outstanding") val principalOutstanding: Dec,
    @SerialName("interest_to_date") val interestToDate: Dec? = null,
    @SerialName("interest_paid") val interestPaid: Dec? = null,
    @SerialName("interest_outstanding") val interestOutstanding: Dec,
    @SerialName("charges_outstanding") val chargesOutstanding: Dec,
    @SerialName("total_outstanding") val totalOutstanding: Dec,
    val status: String,
)

@Serializable data class DebtScheduleDto(
    val id: String,
    @SerialName("debt_id") val debtId: String,
    @SerialName("seq_no") val seqNo: Int,
    @SerialName("due_date") val dueDate: String,
    @SerialName("principal_due") val principalDue: Dec,
    @SerialName("interest_due") val interestDue: Dec,
    @SerialName("total_due") val totalDue: Dec? = null,
    val status: String = "due",
)

@Serializable data class DebtPaymentDto(
    val id: String,
    @SerialName("debt_id") val debtId: String,
    @SerialName("payment_date") val paymentDate: String,
    val amount: Dec,
    @SerialName("principal_portion") val principalPortion: Dec? = null,
    @SerialName("interest_portion") val interestPortion: Dec? = null,
    @SerialName("charges_portion") val chargesPortion: Dec? = null,
    @SerialName("is_early_settlement") val isEarlySettlement: Boolean = false,
    @SerialName("account_id") val accountId: String? = null,
    val notes: String? = null,
)

@Serializable data class DebtChargeDto(
    val id: String,
    @SerialName("debt_id") val debtId: String,
    @SerialName("charge_date") val chargeDate: String,
    val amount: Dec,
    val description: String? = null,
)

@Serializable data class SavingsGoalDto(
    val id: String, val name: String,
    @SerialName("goal_type") val goalType: String = "general",
    @SerialName("currency_code") val currencyCode: String,
    @SerialName("target_amount") val targetAmount: Dec,
    @SerialName("opening_amount") val openingAmount: Dec? = null,
    @SerialName("target_date") val targetDate: String? = null,
    @SerialName("monthly_target") val monthlyTarget: Dec? = null,
    @SerialName("linked_account_id") val linkedAccountId: String? = null,
    val status: String = "active",
    @SerialName("achieved_at") val achievedAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class SavingsContributionDto(
    val id: String,
    @SerialName("goal_id") val goalId: String,
    val kind: String,
    val amount: Dec,
    @SerialName("contribution_date") val contributionDate: String,
    val notes: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
)

@Serializable data class EmergencyFundDto(
    val id: String,
    @SerialName("savings_goal_id") val savingsGoalId: String,
    @SerialName("target_months") val targetMonths: Dec? = null,
    @SerialName("expense_basis") val expenseBasis: String = "avg_3m",
    @SerialName("manual_monthly_expense") val manualMonthlyExpense: Dec? = null,
    val version: Int = 1,
)

@Serializable data class RecurringRuleDto(
    val id: String, val name: String,
    @SerialName("rule_type") val ruleType: String = "transaction",
    val frequency: String,
    @SerialName("interval_count") val intervalCount: Int? = null,
    @SerialName("interval_unit") val intervalUnit: String? = null,
    @SerialName("start_date") val startDate: String,
    @SerialName("end_date") val endDate: String? = null,
    @SerialName("max_occurrences") val maxOccurrences: Int? = null,
    @SerialName("auto_post") val autoPost: Boolean = false,
    val kind: String? = null,
    @SerialName("account_id") val accountId: String? = null,
    val amount: Dec? = null,
    @SerialName("currency_code") val currencyCode: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
    val description: String? = null,
    val status: String = "active",
    @SerialName("paused_until") val pausedUntil: String? = null,
    @SerialName("next_occurrence") val nextOccurrence: String? = null,
    @SerialName("last_generated") val lastGenerated: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class BillDto(
    val id: String, val name: String,
    @SerialName("bill_type") val billType: String? = null,
    @SerialName("consumer_ref") val consumerRef: String? = null,
    @SerialName("expected_amount") val expectedAmount: Dec? = null,
    @SerialName("currency_code") val currencyCode: String,
    @SerialName("account_id") val accountId: String? = null,
    @SerialName("category_id") val categoryId: String? = null,
    @SerialName("recurring_rule_id") val recurringRuleId: String,
    @SerialName("reminder_days") val reminderDays: List<Int>? = null,
    val status: String = "active",
    val notes: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class SubscriptionDto(
    val id: String, val name: String,
    @SerialName("service_category") val serviceCategory: String? = null,
    val amount: Dec,
    @SerialName("currency_code") val currencyCode: String,
    @SerialName("account_id") val accountId: String? = null,
    @SerialName("recurring_rule_id") val recurringRuleId: String,
    @SerialName("trial_ends_on") val trialEndsOn: String? = null,
    val status: String = "active",
    @SerialName("cancelled_at") val cancelledAt: String? = null,
    val website: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class PriceHistoryDto(
    val id: String,
    @SerialName("subscription_id") val subscriptionId: String,
    @SerialName("old_amount") val oldAmount: Dec? = null,
    @SerialName("new_amount") val newAmount: Dec? = null,
    @SerialName("effective_date") val effectiveDate: String? = null,
)

@Serializable data class HouseholdDto(
    val id: String, val name: String,
    @SerialName("base_currency") val baseCurrency: String? = null,
    @SerialName("created_by") val createdBy: String? = null,
    val version: Int = 1,
)

@Serializable data class HouseholdMemberDto(
    val id: String,
    @SerialName("household_id") val householdId: String,
    @SerialName("user_id") val userId: String,
    val role: String,
    val status: String = "active",
    @SerialName("display_name") val displayName: String? = null,
    val version: Int = 1,
)

@Serializable data class JoinCodeDto(
    val code: String,
    val role: String = "member",
    @SerialName("expires_at") val expiresAt: String,
)

@Serializable data class HouseholdBalanceDto(
    @SerialName("user_id") val userId: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("currency_code") val currencyCode: String,
    val paid: Dec, val share: Dec, val net: Dec,
)

@Serializable data class InvitationDto(
    val id: String,
    @SerialName("household_id") val householdId: String,
    val email: String, val role: String = "member", val status: String = "pending",
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable data class SharedExpenseDto(
    val id: String,
    @SerialName("household_id") val householdId: String,
    @SerialName("paid_by") val paidBy: String,
    @SerialName("entry_type") val entryType: String = "expense",
    val description: String,
    val amount: Dec,
    @SerialName("currency_code") val currencyCode: String,
    @SerialName("expense_date") val expenseDate: String,
    @SerialName("split_method") val splitMethod: String = "equal",
    @SerialName("created_by") val createdBy: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class DocumentDto(
    val id: String, val title: String,
    @SerialName("doc_type") val docType: String = "other",
    @SerialName("storage_bucket") val storageBucket: String = "documents",
    @SerialName("storage_path") val storagePath: String,
    @SerialName("mime_type") val mimeType: String,
    @SerialName("size_bytes") val sizeBytes: Int,
    @SerialName("expires_on") val expiresOn: String? = null,
    val notes: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class NotificationDto(
    val id: String,
    @SerialName("notification_type") val type: String,
    val channel: String,
    val title: String,
    val body: String? = null,
    @SerialName("deep_link") val deepLink: String? = null,
    @SerialName("sent_at") val sentAt: String? = null,
    @SerialName("read_at") val readAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val version: Int = 1,
)

@Serializable data class SessionDto(
    val id: String,
    @SerialName("device_id") val deviceId: String? = null,
    @SerialName("user_agent") val userAgent: String? = null,
    @SerialName("last_active_at") val lastActiveAt: String? = null,
    @SerialName("revoked_at") val revokedAt: String? = null,
)

@Serializable data class DeviceDto(
    val id: String, val platform: String,
    @SerialName("device_name") val deviceName: String? = null,
    val model: String? = null,
    @SerialName("app_version") val appVersion: String? = null,
    @SerialName("last_seen_at") val lastSeenAt: String? = null,
    @SerialName("revoked_at") val revokedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class ExportRequestDto(
    val id: String,
    @SerialName("export_type") val exportType: String,
    val format: String,
    val status: String,
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable data class AttachmentDto(
    val id: String,
    @SerialName("transaction_id") val transactionId: String? = null,
    val kind: String = "receipt",
    @SerialName("storage_bucket") val storageBucket: String = "receipts",
    @SerialName("storage_path") val storagePath: String,
    @SerialName("mime_type") val mimeType: String = "image/jpeg",
    @SerialName("size_bytes") val sizeBytes: Long = 0,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class TagDto(
    val id: String, val name: String, val color: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class TransactionTagDto(
    val id: String,
    @SerialName("transaction_id") val transactionId: String,
    @SerialName("tag_id") val tagId: String,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val version: Int = 1,
)

@Serializable data class AppConfigDto(
    val platform: String,
    @SerialName("min_supported_version") val minSupportedVersion: String,
    @SerialName("latest_version") val latestVersion: String,
    @SerialName("update_message") val updateMessage: String? = null,
    @SerialName("store_url") val storeUrl: String? = null,
)

@Serializable data class CommitteeDto(
    val id: String,
    val name: String,
    @SerialName("organizer_name") val organizerName: String? = null,
    @SerialName("i_am_organizer") val iAmOrganizer: Boolean = false,
    @SerialName("currency_code") val currencyCode: String,
    @SerialName("installment_amount") val installmentAmount: Dec,
    @SerialName("members_count") val membersCount: Int,
    val frequency: String = "monthly",
    @SerialName("start_date") val startDate: String,
    @SerialName("my_payout_round") val myPayoutRound: Int,
    @SerialName("account_id") val accountId: String,
    val status: String = "active",
    val notes: String? = null,
    val version: Int = 1,
)

@Serializable data class CommitteePaymentDto(
    val id: String,
    @SerialName("committee_id") val committeeId: String,
    @SerialName("round_no") val roundNo: Int,
    val kind: String,
    val amount: Dec,
    @SerialName("paid_on") val paidOn: String,
    @SerialName("transfer_id") val transferId: String? = null,
    val notes: String? = null,
    val version: Int = 1,
)
