# Open Decisions (need product-owner approval before Phase 2)

Each item is either where the brief conflicts with another requirement or with how money works in practice, or where the brief left a gap. Each has a recommendation, and the recommendation is what Phase 1 implements unless stated.

| ID | Topic | Brief says | Issue | Recommendation (implemented) |
|---|---|---|---|---|
| D-01 | PKR precision | "PKR → 0 decimals" | Bank, card and wallet statements in Pakistan show paisa; rounding entries to whole rupees breaks reconciliation | Store/calc at ISO precision (PKR 2), **display 0 by default**, show paisa whenever non-zero; user setting to always show |
| D-02 | 10 failed PIN attempts | Android: "wipe"; §7: "account lock + notification" | A server-wide account lock lets a thief holding the phone lock the owner out everywhere | Wipe local data on that device + revoke that device's session + security alert; no global account lock |
| D-03 | Conflict resolution | "LWW by updated_at; flag > 24 h" **and** "simultaneous edits must not silently destroy data" | Pure LWW silently drops one edit | Version check; disjoint fields merge; non-financial same-field conflicts → LWW with loser kept; **financial** same-field conflicts and > 24 h stale edits → user review |
| D-04 | EMI expense recognition | not specified | Two valid conventions | Purchase principal = one expense on purchase date; markup = expense when each installment is billed |
| D-05 | Compound-interest personal loans | "simple + compound" | Ad-hoc compounding without a schedule is ambiguous (period? capitalisation?) | v1: none / simple (Actual/365) / scheduled (reducing balance, flat). Compound = model as scheduled. Revisit if users need it |
| D-06 | Health score thresholds | weights only | Thresholds needed | Savings 20 % full; DTI 10–50 %; utilisation 30–90 %; EF target months; no score if < 50 points measurable |
| D-07 | Row deletion | "users can SELECT/INSERT/UPDATE/DELETE own rows" | Hard deletes break sync tombstones and the "no silent deletion of financial records" rule | No DELETE privilege; soft delete everywhere; purge only through account erasure/retention jobs |
| D-08 | Web OCR | "Google Vision API on web" **and** "no image sent to server unless user chooses" | Contradiction | In-browser OCR (Tesseract.js, WASM) by default; Google Vision only on explicit per-receipt opt-in |
| D-09 | Web cookie SameSite | Strict | Strict breaks OAuth and email-link returns | `Lax` + POST-only state changes + Origin checks |
| D-10 | Rate limiter store | "Upstash Redis or in-memory" | In-memory isn't shared across Edge Function instances | Upstash (needs account); in-memory only in dev |
| D-11 | Document vault "encrypted" | "encrypted at rest" | Supabase Storage already encrypts at rest; client-side E2E encryption is a bigger feature (key recovery) | v1: at-rest + private bucket + 1 h signed URLs; v1.1: optional client-side encryption |
| D-12 | Mobile PDF/XLSX | "iText / Apache POI" on Android | iText 7 is AGPL (needs a commercial licence for a closed app); generating exports on three platforms risks numbers diverging | Server-rendered exports (one implementation); on-device fallback with `PdfDocument`/`UIGraphicsPDFRenderer` only if offline export is required |
| D-13 | Domains & identifiers | — | Placeholders used: `promoney.pk`, `com.promoney`, `pk.promoney` | Confirm real domain, Android package and iOS bundle id (they can't change after store release) |
| D-14 | Minimum OS versions | iOS 17+ (SwiftData) or 15+ (Core Data) | Trade-off between reach and modern APIs | iOS 17+, Android 8.0 (API 26)+ |
| D-15 | AI default | AI insights feature | Privacy | LLM narrative **opt-in** (default off); rules/statistics insights on by default (no data leaves Supabase) |
