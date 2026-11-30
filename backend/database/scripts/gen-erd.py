#!/usr/bin/env python3
"""Generates docs/database/erd.md (Mermaid ER diagrams, one per domain) from the
live catalog of a database migrated with backend/supabase/migrations.

    PGHOST=... PGPORT=... PGUSER=... python3 backend/database/scripts/gen-erd.py promoney_test > docs/database/erd.md
"""
import subprocess, sys
from collections import defaultdict

db = sys.argv[1] if len(sys.argv) > 1 else "promoney_test"

def q(sql):
    out = subprocess.run(["psql", "-X", "-q", "-t", "-A", "-F", "\t", "-d", db, "-c", sql],
                         check=True, capture_output=True, text=True).stdout
    return [line.split("\t") for line in out.rstrip("\n").splitlines() if line]

cols = q("""
select c.table_name, c.column_name,
       case when c.data_type = 'USER-DEFINED' then c.udt_name
            when c.data_type = 'numeric' and c.numeric_precision is not null then 'numeric_' || c.numeric_precision || '_' || c.numeric_scale
            when c.data_type = 'character' then 'char_' || c.character_maximum_length
            else replace(replace(c.data_type, ' ', '_'), 'timestamp_with_time_zone', 'timestamptz') end,
       coalesce((select 'PK' from information_schema.table_constraints tc
                   join information_schema.key_column_usage k on k.constraint_name = tc.constraint_name and k.table_schema = tc.table_schema
                  where tc.table_schema = 'public' and tc.table_name = c.table_name and tc.constraint_type = 'PRIMARY KEY'
                    and k.column_name = c.column_name limit 1), '')
  from information_schema.columns c
  join information_schema.tables t on t.table_schema = c.table_schema and t.table_name = c.table_name and t.table_type = 'BASE TABLE'
 where c.table_schema = 'public'
 order by c.table_name, c.ordinal_position""")

fks = q("""
select distinct cl.relname, ref.relname, a.attname
  from pg_constraint con
  join pg_class cl on cl.oid = con.conrelid
  join pg_class ref on ref.oid = con.confrelid
  join pg_namespace n on n.oid = cl.relnamespace
  join pg_attribute a on a.attrelid = con.conrelid and a.attnum = con.conkey[1]
 where con.contype = 'f' and n.nspname = 'public'
 order by 1, 2""")

fk_cols = defaultdict(set)
for t, ref, col in fks:
    fk_cols[t].add(col)

DOMAINS = [
    ("Identity, devices & households",
     ["profiles", "user_settings", "user_devices", "user_sessions", "households", "household_members",
      "household_invitations", "shared_expenses", "shared_expense_splits", "shared_budgets"]),
    ("Core ledger",
     ["accounts", "categories", "merchants", "tags", "transactions", "transaction_tags", "transaction_attachments",
      "transfers", "merchant_category_rules", "currencies", "exchange_rates"]),
    ("Credit cards & EMI",
     ["accounts", "transactions", "credit_cards", "credit_card_transactions", "card_statements",
      "card_installment_plans", "card_installments"]),
    ("Debts, savings & budgets",
     ["accounts", "transactions", "debts", "debt_schedule", "debt_payments", "debt_charges", "transfers",
      "savings_goals", "savings_contributions", "emergency_funds", "budgets", "budget_categories", "budget_history",
      "categories"]),
    ("Recurring, bills, subscriptions & notifications",
     ["recurring_rules", "recurring_instances", "transactions", "bills", "subscriptions", "subscription_price_history",
      "reminders", "notification_log", "accounts", "categories", "merchants"]),
    ("Platform: sync, audit, exports, AI, webhooks",
     ["profiles", "user_devices", "sync_changes", "sync_queue", "sync_metadata", "sync_conflicts", "audit_logs",
      "user_data_exports", "documents", "ai_insights", "webhooks", "webhook_deliveries", "app_config"]),
]

by_table = defaultdict(list)
for t, c, ty, pk in cols:
    by_table[t].append((c, ty, pk))

COMMON = {"created_at", "updated_at", "deleted_at", "version"}
print("# Database Entity-Relationship Diagrams\n")
print("> **Generated** from the migrated database by `backend/database/scripts/gen-erd.py` — do not edit by hand.")
print("> Every user-data table also has `created_at`, `updated_at`, `deleted_at` (soft delete) and `version` "
      "(optimistic locking); they are omitted below for readability. All foreign keys to user-owned rows are "
      "composite `(id, user_id)` keys, which makes cross-user references impossible.\n")
print(f"**{len(by_table)} tables, {len(fks)} foreign-key relationships.** Profiles reference `auth.users` (Supabase Auth).\n")
for title, tables in DOMAINS:
    print(f"## {title}\n\n```mermaid\nerDiagram")
    shown = set(tables)
    for t in tables:
        print(f"  {t} {{")
        for c, ty, pk in by_table[t]:
            if c in COMMON:
                continue
            key = "PK" if pk else ("FK" if c in fk_cols[t] else "")
            print(f"    {ty} {c}{(' ' + key) if key else ''}")
        print("  }")
    for t, ref, col in fks:
        if t in shown and ref in shown and not (t == ref and col == "id"):
            if t == ref:
                print(f'  {ref} ||--o{{ {t} : "{col} (self)"')
            else:
                print(f'  {ref} ||--o{{ {t} : "{col}"')
    print("```\n")
unassigned = sorted(set(by_table) - {t for _, ts in DOMAINS for t in ts})
if unassigned:
    print("Tables not shown in a domain diagram: " + ", ".join(unassigned))
