package com.promoney.app.ui.shell

/** Every in-app destination. Deep links (promoney://…) map onto these in ProMoneyNavHost. */
object R {
    const val HOME = "home"
    const val TXNS = "transactions"
    const val PLAN = "plan"
    const val MORE = "more"
    const val STATS = "stats"

    fun txn(id: String) = "txn/$id"
    fun txnNew(kind: String = "expense", ocr: String? = null, accountId: String? = null) =
        "txn/new?kind=$kind" + (ocr?.let { "&ocr=" + android.net.Uri.encode(it) } ?: "") + (accountId?.let { "&account=$it" } ?: "")
    fun txnEdit(id: String) = "txn/edit/$id"
    fun transfer(purpose: String = "transfer", to: String? = null) = "transfer?purpose=$purpose" + (to?.let { "&to=$it" } ?: "")
    const val SCAN = "scan"

    const val ACCOUNTS = "accounts"
    const val ACCOUNT_NEW = "account/new"
    fun account(id: String) = "account/$id"

    const val BUDGETS = "budgets"
    const val BUDGET_NEW = "budget/new"
    fun budget(id: String) = "budget/$id"

    const val CARDS = "cards"
    fun card(id: String) = "card/$id"
    fun statement(cardId: String, id: String) = "card/$cardId/statement/$id"
    const val EMIS = "emi"
    const val COMMITTEES = "committees"
    const val COMMITTEE_NEW = "committee/new"
    fun emi(id: String) = "emi/$id"
    fun emiNew(cardId: String) = "emi/new/$cardId"

    const val DEBTS = "debts"
    const val DEBT_NEW = "debt/new"
    fun debt(id: String) = "debt/$id"
    fun committee(id: String) = "committee/$id"
    fun debtSchedule(id: String) = "debt/$id/schedule"
    fun debtEdit(id: String) = "debt/$id/edit"
    fun committeeEdit(id: String) = "committee/$id/edit"
    const val PAYOFF = "payoff"

    const val SAVINGS = "savings"
    const val SAVINGS_NEW = "savings/new"
    fun savings(id: String) = "savings/$id"
    const val EMERGENCY = "emergency"

    const val BILLS = "bills"
    const val BILL_NEW = "bill/new"
    fun bill(id: String) = "bill/$id"
    fun billEdit(id: String) = "bill/$id/edit"
    const val SUBS = "subscriptions"
    const val SUB_NEW = "subscription/new"
    fun subscriptionEdit(id: String) = "subscription/$id/edit"
    fun sub(id: String) = "subscription/$id"
    const val RECURRING = "recurring"
    const val RECURRING_NEW = "recurring/new"
    const val CALENDAR = "calendar"

    const val REPORTS = "reports"
    const val EXPORT = "export"
    const val FAMILY = "family"
    const val INSIGHTS = "insights"
    const val NOTIFICATIONS = "notifications"
    const val SETTINGS = "settings"
    const val SECURITY = "security"
    const val PROFILE = "profile"
    const val PRIVACY = "privacy"
    const val ABOUT = "about"
    const val PRIVACY_POLICY = "legal-privacy"
    const val TERMS = "legal-terms"
    const val SYNC = "sync"
    const val CATEGORIES = "categories"
    const val DASHBOARD_LAYOUT = "dashboard-layout"
    const val TAGS = "tags"
}
