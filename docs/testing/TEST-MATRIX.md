# Business-Rule Test Traceability Matrix

Traceability between verified business rules in [`BUSINESS-RULES.md`](BUSINESS-RULES.md) and their automated or backlog tests.

- **Categories:** `unit`, `business`, `integration`, `contract`, `state-machine`, `concurrency`, `property`, `security`, `resilience`, `e2e`, `regression(ERROR-n)`, `device(TEST-BACKLOG id)`
- **Statuses:** `COVERED`, `WEAK`, `NONE`, `AMBIGUOUS`, `OBSOLETE`
- **Checker:** `python tools/testing/check_matrix.py` (added in Stage 1)

| Rule ID | Rule (short) | Test(s) | Category | Expected behaviour | Status | Last verified (commit, date, result) |
|---|---|---|---|---|---|---|
