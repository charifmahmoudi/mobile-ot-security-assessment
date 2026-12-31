# Golden Customer Assessment

This directory is the deterministic integration contract for pilot issue #6 and later P0-WATER work. It represents one bounded raw-water intake pumping-control segment and contains no customer data or dependency on an external service.

- `case.json` fixes the assessment question, authority, exact `/32` Modbus target, exclusions, methods, stop conditions and data policy.
- `expected-inventory.csv` is customer-declared baseline data. Tests must preserve it as an expected/source layer rather than treat it as observed identity.
- `passive-evidence.json` is deterministic imported evidence with explicit visibility limits.
- `expected-outcomes.json` fixes the reconciliation and reporting expectations later pilot issues must extend rather than silently replace.

The fixture intentionally includes an excluded engineering workstation, an unobserved VFD and an unexpected endpoint so a passing implementation cannot equate a port list with a reconciled inventory.

## Offline reconciliation sample

The four-row lifecycle seed above remains unchanged. The separate `reconciliation/` directory tests the pre-review phase, before any identity follow-up. All names, addresses and identifiers are synthetic. Nothing in these files authorizes collection.

- `expected.csv`: 18 customer records, including one excluded workstation.
- `observations.csv`: 16 simulated observations, including independent nameplate records. These are normalized test inputs, not a capture or proof of field work.
- `review.csv`: expected proposals only. Twelve serials are corroborated, two MAC/IP pairs remain probable, one reused address conflicts, two expected devices are not observed, and one is excluded. An unexpected observation adds a nineteenth row.

Run `python3 tools/verify_golden_fixture.py` for structure and counts, then `gradle :core-domain:test --tests '*ReconciliationTest'` for row-by-row matching. No proposal writes accepted inventory or substitutes for an assessor decision.
