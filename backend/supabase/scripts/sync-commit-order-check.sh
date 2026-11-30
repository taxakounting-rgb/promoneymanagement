#!/usr/bin/env bash
# Verifies the core sync guarantee with two real concurrent connections:
# a transaction that STARTED writing first but COMMITS last must receive the
# higher sync sequence number, so a client cursor taken in between cannot skip it.
# Requires a database prepared by test-local.sh (migrations + tests schema).
set -euo pipefail
db="${PM_TEST_DB:-promoney_test}"
q() { psql -X -q -t -A -v ON_ERROR_STOP=1 -d "$db" "$@"; }

uid="$(q -c "select tests.create_user('order-' || gen_random_uuid() || '@example.com')")"
A=$(q -c "select gen_random_uuid()"); B=$(q -c "select gen_random_uuid()")

# Session A: writes first, holds its transaction open, commits last.
q <<SQL &
begin;
select tests.login_as('$uid');
insert into public.accounts (id, name, type, currency_code) values ('$A', 'A', 'cash', 'PKR');
select pg_sleep(2);
commit;
SQL
sleep 0.7
# Session B: writes second, commits first. A pull now must not let the cursor pass A.
q <<SQL
begin;
select tests.login_as('$uid');
insert into public.accounts (id, name, type, currency_code) values ('$B', 'B', 'cash', 'PKR');
commit;
SQL
cursor_after_b="$(q -c "select max(seq) from public.sync_changes where scope_id = '$uid'")"
seen_a_early="$(q -c "select count(*) from public.sync_changes where row_id = '$A'")"
wait
seq_a="$(q -c "select seq from public.sync_changes where row_id = '$A'")"
seq_b="$(q -c "select seq from public.sync_changes where row_id = '$B'")"
echo "seq(B, committed first)=$seq_b  seq(A, committed last)=$seq_a  cursor after B=$cursor_after_b  A visible before commit=$seen_a_early"
if [[ "$seen_a_early" == "0" && "$seq_a" -gt "$cursor_after_b" ]]; then
  echo "PASS sync commit-order: late-committing write is above every earlier cursor"
else
  echo "FAIL sync commit-order"; exit 1
fi
