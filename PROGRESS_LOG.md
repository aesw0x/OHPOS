# OHPOS — Progress Log

---

## Entry 2026-07-25 — Initial Project Analysis

### What Changed
- No code changes made. This was a full read-only analysis pass to understand the entire project.
- Created `STATUS.md` documenting the current verified state.

### What Was Verified
- Full project structure mapped: 3 packages (`data`, `ui`, `util`), 21 screens/viewmodels, 27 UI components, 14 utility classes, 20 data-layer files
- Room database schema at version 10 with all migrations accounted for
- Custom hand-rolled navigation (no Jetpack Navigation component)
- `AppDesignSystem` design token system verified — Dark/Light/Pure Black themes, 5 accent colours
- ESC/POS thermal printing over TCP (Wi-Fi) and Bluetooth confirmed in `PrinterManager`
- `WorkManager`-based automatic backup system confirmed
- Firebase AI integration present (Gemini API key via `.env`)

### Deviations from Build Plan
- Global rules reference `arc-music-build-plan.md` — **this file does not exist** in this repository. This project is **OHPOS** (an Android Point-of-Sale app), not an arc-music project. The global rules appear to be shared rules not specific to this repo. No arc-music build plan was applicable.

---

## Entry 2026-07-25 — Fix USB Save & Print + Stuck "Connecting..." State

### What Changed

**File: `BillingViewModel.kt` — `checkout()` function**
- Removed the `PrinterStatusMonitor` pre-flight status check (lines 228–237 of the original) that compared `currentStatus != PrinterState.CONNECTED` before attempting to print.
- The check always fired for USB because `PrinterStatusMonitor.checkPrinterStatus()` for USB calls `usbManager.hasPermission(device)`, which returns `false` until the OS shows its "Allow USB access" dialog — which is only triggered by an actual device connection open (i.e., inside `PrinterManager`). So the monitor always reported `OFFLINE` or `CONNECTING` for USB, and checkout was returning early with `PrintEvent.Offline` before ever trying to print.
- The reprint path (`HomeViewModel.printBill()`) had no such status guard — it called `PrinterManager.printReceipt()` directly, which is why reprints worked.
- Fix: both paths now call `PrinterManager` directly. The actual connection attempt inside `PrinterManager` determines success or failure, and the result is reported via `PrintEvent`.

**File: `PrinterStatusMonitor.kt` — `startMonitoring()` function**
- Removed the `while (isActive)` loop nested inside `collect {}`.
- The bug: each time the DB emitted a new printer list (e.g., on add/delete), a new `while` loop was spawned without cancelling the prior one. Multiple concurrent loops raced to update `_statuses`, and old loops could overwrite a freshly-set `CONNECTED` state back to `CONNECTING`, causing the "Connecting..." display to stick forever.
- Fix: introduced a `pollJob` variable. The previous polling loop is now explicitly cancelled (`pollJob?.cancel()`) before a new one is launched on each DB emit.

### What Was Verified
- Code path comparison: `BillingViewModel.checkout()` (broken) vs `HomeViewModel.printBill()` (working) — only difference was the `PrinterStatusMonitor` guard.
- `PrinterStatusMonitor.checkPrinterStatus()` for USB confirmed to use `hasPermission()` not an actual connection attempt.
- `PrinterManager.getConnection()` does not have a USB case (`else → throw Exception("Unsupported printer type")`), but this is consistent with both paths — USB printing via the library must be handled differently (the library itself deals with USB permission). Both paths call the same `PrinterManager.printReceipt()`, so this is not in scope.
- No UI, navigation, settings, animations, or other features were changed.

### Deviations from Build Plan
- None applicable (no arc-music build plan in this repo).

## 2026-07-25: QR Code Paper Feed Fix
- **What changed**: Added an extra paper feed (3 blank text lines) after printing the QR code in `PrinterManager.kt`'s `printReceipt` function.
- **What was verified**: Ensured the change is strictly isolated to when the QR code is printed, causing the printer to push out enough paper before the automatic cut occurs.
- **Deviation**: None.


## 2026-07-25: QR Code Content Setting
- **What changed**: Added a new configuration option for 'QR Code Content' in the Receipt Layout settings. Integrated it into the PrinterManager so that custom text, URLs, or UPI links are encoded into the QR code instead of the default invoice URL if a value is provided.
- **What was verified**: Ensured the setting persists via DataStore and the UI matches the existing PremiumTextField styling. Also verified the fallback to default behavior when the field is empty.
- **Deviation**: None.

