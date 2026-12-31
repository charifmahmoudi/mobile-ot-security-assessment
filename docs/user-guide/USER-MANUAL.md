# Atlas OT Scout — guided user manual

This manual explains **how to operate the current application workflow**. It does not maintain an independent capability/status matrix. Before field or demo use, check [IMPLEMENTATION.md](../../IMPLEMENTATION.md) for what executes and [E2E-ACCEPTANCE.md](../testing/E2E-ACCEPTANCE.md) for what the test environment proves.

The working journey is:

**Prepare → Collect → Review → Reason → Report.**

Normative assessment rules are in [ASSESSMENT-METHOD.md](../poc/ASSESSMENT-METHOD.md); exact active/passive packet behavior is in [NETWORK-EXECUTION.md](../architecture/NETWORK-EXECUTION.md).

## 1. Select the correct site

![Choose an existing site or create a new one](screenshots/01-site-selection-api35.png)

Choose the authorized operating context before collecting evidence. The included North Water Treatment Plant is sample/demo data and must not be treated as field evidence.

Evidence assigned to the wrong site or process area can produce a misleading working inventory.

### Establish professional authority first

For the pilot journey, choose **Prepare Golden Customer Assessment**. Review the customer, site, process area, assessment question, requested decision, exact `/32` target, exclusion, approved methods, stop conditions, data policy and named roles. Creating the record moves it to `AWAITING_AUTHORIZATION`; it does not unlock collection.

Record the operational and security approvals as distinct actions. Atlas binds the resulting authorization to the exact scope and data-policy fingerprints. Start protected collection only after the workspace reports `AUTHORIZED`. Closing and reopening the app resumes the same encrypted case and audit history.

## 2. Create a site workspace

| Site and industry | Technology context | Review and create |
|---|---|---|
| ![New-site identity step](screenshots/02-new-site-api35.png) | ![New-site vendor step](screenshots/02b-new-site-vendors-api35.png) | ![New-site review step](screenshots/02c-new-site-review-api35.png) |

1. **Site:** enter the site name and authorized location/process area.
2. **Technology context:** select vendors only when prior drawings/contracts/inventory justify them, or explicitly skip.
3. **Review:** verify context, language and local workspace settings before creation.

Vendor context is prior knowledge, not discovery. It becomes an accepted asset fact only after evidence/review.

## 3. Use the site dashboard

![Site assessment dashboard](screenshots/03-site-dashboard-api35.png)

The five work areas are:

| Destination | Use it for |
|---|---|
| Overview | Assessment state, evidence coverage and next decision |
| Collect | Choose the evidence method that matches the question and authorization |
| Assets | Review observations and the working inventory model |
| Findings | Review evidence-linked draft conditions |
| Report | Inspect readiness blockers and handoff state |

Use the recommended next action as guidance, not as authorization. Authorization and evidence sufficiency still control the method.

## 4. Choose an evidence method

![Passive and active collection methods](screenshots/04-collection-methods-api35.png)

Use the least intrusive method that can answer the question.

| Situation | Method | Network effect |
|---|---|---|
| Approved PCAP/PCAPNG is available | Analyze imported capture | No packet transmission |
| Approved SPAN/TAP passive path is available on a supported appliance | Observe passive interface | Receive-only capture path |
| One exact Modbus controller is explicitly authorized | Identify one known controller | One bounded active identity request |
| Scope, target or visibility is uncertain | Stop | Obtain the missing authorization/evidence |

Whether a live passive or other collection path is currently usable is answered only by [IMPLEMENTATION.md](../../IMPLEMENTATION.md) and the appliance compatibility evidence.

## 5. Analyze an imported capture

### Prepare the evidence

Record the original capture source, collection point/time, operator where known, authorization/handling context and source file.

### Import and review

1. Choose **Analyze PCAP / PCAPNG**.
2. Select the approved file through Android's document picker.
3. Review filename/hash, packet/time summary, protocols and visibility context.
4. Review each proposed endpoint/role/identity and its confidence.
5. Select only observations you are prepared to accept into the working inventory.
6. Add the selected observations; leave unresolved records outside accepted inventory until reviewed.

![Passive Modbus observations awaiting review](screenshots/08-passive-modbus-api35.png)

A capture is a visibility sample. Absence from a capture is not proof that an asset is absent from the process area.

## 6. Use live passive capture only with the approved path

When the dedicated passive capability is available and qualified for the environment, choose the SPAN/TAP method only after confirming the intended capture source and interface.

| Capture boundary | Result review |
|---|---|
| ![Capture broker ready](screenshots/05-live-span-ready-api35.png) | ![Live passive result](screenshots/06-live-span-result-api35.png) |

The application-facing passive path is receive-only by contract, but whole-segment visibility still depends on correct SPAN/TAP delivery. An ordinary Ethernet connection does not provide arbitrary switched-network visibility.

Do not infer hardware qualification from the existence of this screen; use [IMPLEMENTATION.md](../../IMPLEMENTATION.md) and [COMPATIBILITY-MATRIX.md](../appliance/COMPATIBILITY-MATRIX.md).

## 7. Identify one authorized Modbus device

Before starting, open an authorized professional case and start its protected collection window. The Case App restores the recorded authorization, exact scope and data policy before it offers the active identity action.

![Active authorization and exact scope form](screenshots/05-active-authorization-api35.png)

1. Confirm that the displayed case reference and process area match the professional workspace.
2. Enter the exact target and Modbus unit ID; the authorized CIDR is read from the case.
3. Review the displayed operation boundary and restored authorization identity.
4. Execute once. The domain guard checks collecting state, time, operation, target scope and exclusions again immediately before the broker grant is issued.

If the target is outside the case scope, Atlas refuses the action. Return to preparation/approval rather than widening the scope to make validation pass.

![Out-of-scope target blocked locally](screenshots/06-out-of-scope-blocked-api35.png)

The initial active operation is the bounded Modbus basic device-identification request defined in [NETWORK-EXECUTION.md](../architecture/NETWORK-EXECUTION.md). The user workflow provides no subnet sweep, port sweep, unit-ID sweep, register read/write or credential operation.

### Interpret the result

![Controller identity result](screenshots/09-active-pymodbus-api35.png)

| Result class | Interpretation |
|---|---|
| Identity evidence | Supported device-identification objects were returned; corroborate before accepting the asset identity |
| Service evidence | A Modbus service response exists but reliable model identity was not established |
| Rejected/failed action | Preserve the reason and fix authorization/context if appropriate; do not broaden scope |

## 8. Review the inventory

In a collecting professional case with offline import authorized, select **Review expected inventory**. Choose a local UTF-8 CSV (up to 64 records, 32 columns and 256 KiB). Map an identifier or name and an explicit scope_status column (in_scope or excluded). Check the preview before saving. The declaration and mapping are fixed for this revision.

Choose **one** comparison source: a supported offline capture or a sheet with unique id, source (PHYSICAL or PASSIVE_CAPTURE), identifying fields such as ip, mac, model and serial, and optionally observed_at (UTC ISO timestamp). Only attest physical rows you independently checked against nameplates. Review before ending collection: accepting observations advances to reconciliation. It does not accept inventory.

Open a suggestion to compare source fields and rationale. Record a reason before deciding. A conflict remains visible. Not observed refers to this sample only. Return to the professional case to reopen the encrypted history. The sample-site workflow below is separate.

![Searchable and filterable asset inventory](screenshots/07-asset-inventory-api35.png)

The inventory is a reviewed evidence model, not a scan-result list.

For each relevant record ask:

- Is this a new asset candidate, corroboration or a conflict?
- What source supports each identity attribute?
- What remains unverified?
- Is the visibility strong enough for the conclusion?

Use the process/zone view as a review aid. Missing communication in the available evidence is not proof that a connection does not exist.

## 9. Review findings and report readiness

Findings keep evidence/confidence separate from operational consequence. Protocol presence alone is not automatically a vulnerability or business-impact conclusion.

The Report area shows readiness blockers. A professional handoff should remain blocked until the required authorization, evidence review and release controls exist under the P0 method.

![Report readiness with explicit blockers](screenshots/10-guided-report-readiness-api35.png)

## 10. Safe-stop rules

Stop and escalate when:

- authorization, target, scope, unit ID, operating window or interface is uncertain;
- the observed result conflicts with a physical label or authoritative record and cannot be reconciled safely;
- passive visibility is insufficient for the requested conclusion;
- the environment shows instability or a stop condition defined by the authorization/method occurs.

Never use a broader network action as a fallback for missing authorization or insufficient evidence.

## 11. Demonstration and provenance

Use the maintained [presenter script](../product/DEMO-SCRIPT.md) for a short demo. Screenshot provenance is recorded separately in [EMULATOR-SCREENSHOTS.md](../testing/EMULATOR-SCREENSHOTS.md); pinning a historical CI run there does not make that run the repository's permanent current-status authority.
