# OHPOS — Project Status

**Last Updated:** 2026-07-25

## What Is Built & Verified

### Core App (Android — Jetpack Compose)
- ✅ **MainActivity** — Entry point with splash screen, printer status monitor, notification channels, edge-to-edge display
- ✅ **MainScreen** — Custom animated receipt splash → tab-based navigation shell with back-press handling
- ✅ **Navigation** — Custom swipe-based tab navigation (no Jetpack Navigation component), `SettingsNavGraph` for settings sub-destinations
- ✅ **Design System** — `AppDesignSystem` / `AppTheme` with Dark / Pure Black / Light themes, 5 accent colour options, Google Sans font family, full token system (spacing, radius, elevation, dimensions)

### Screens
- ✅ **HomeScreen** — Today's orders/sales stats, recent orders (3), top 3 menu items, invoice preview overlay, transaction history
- ✅ **BillingScreen** — Order creation (Restaurant / Delivery mode), item selection, quantity management, payment method, GST + discount, checkout + print flow
- ✅ **MenuScreen** — Menu item management, category filtering, add/edit items, PDF import for bulk menu upload, image support via Coil
- ✅ **ReportsScreen** — Day-range picker, sales statistics (bar chart, donut chart), export to PDF, day-closing trigger
- ✅ **DayClosingScreen** — Business day summary, close + generate closing report
- ✅ **SettingsScreen** — Appearance, receipt layout, printer management, GST configuration, notifications, backup
- ✅ **PrinterSettingsScreen** — Add Wi-Fi / Bluetooth / USB printers, set default, test print, paper size
- ✅ **ReceiptLayoutScreen** — Customise receipt header/footer fields and printed field toggles
- ✅ **AutoBackupSettingsScreen** — Schedule automatic DB backups via WorkManager
- ✅ **ProfileScreen** — Restaurant profile editing
- ✅ **DeletionRequestsScreen** — Manager-approval workflow for bill deletion

### Data Layer (Room v10)
- ✅ **Entities:** `MenuItem`, `Bill`, `BillItem`, `SavedPrinter`, `RestaurantProfile`, `DailyClosure`
- ✅ **DAOs:** `MenuDao`, `BillDao`, `PrinterDao`, `RestaurantProfileDao`, `DailyClosureDao`
- ✅ **Migrations:** 4→5, 5→6, 6→7, 7→8, 8→9, 9→10
- ✅ **DataStore Repos:** `AppearancePreferencesRepository`, `GstPreferencesRepository`, `PrinterPreferencesRepository`, `NotificationPreferencesRepository`, `DailyClosingPreferencesRepository`, `AutoBackupPreferencesRepository`

### Utilities
- ✅ **PrinterManager** — ESC/POS thermal printing over Wi-Fi (TCP) and Bluetooth; mutex-guarded coroutine printing
- ✅ **PrinterStatusMonitor** — Background connectivity checker
- ✅ **PdfGenerator** — Android `PdfDocument`-based report/receipt PDF generation
- ✅ **PdfParser / RowSegmentMenuParser** — Parse imported PDFs to seed menu items
- ✅ **BackupRestoreManager / AutomaticBackupManager / AutoBackupWorker** — WorkManager-based automatic backups
- ✅ **AppNotificationManager** — Notification channels + push for deletion requests, printer errors, day closing reminders
- ✅ **PinManager** — Manager-PIN security for deletion approvals
- ✅ **CurrencyFormatter** — Indian Rupee formatting
- ✅ **DiscoveryHelper** — Bluetooth device discovery

### UI Components
- ✅ Custom bottom navigation with animated pill indicator
- ✅ `SwipeActionCard` — Swipe-to-reveal action cards for bills
- ✅ `InvoicePreviewOverlay` — Full invoice preview with print action
- ✅ `PinEntryDialog` — Manager PIN entry with biometric fallback
- ✅ `StatisticsCard`, `BarChart`, `DonutChart` — Analytics components
- ✅ `PdfImportReviewOverlay`, `AddMenuItemForm`, `MenuItemCard`, `MenuManagementCard`
- ✅ `PremiumBottomSheet`, `PremiumModalOverlay`, `PremiumTextField`

## What's Next / Known Issues

- 🟢 **ADDED (2026-07-25):** Added a new configuration option for 'QR Code Content' in the Receipt Layout settings. Integrated it into the PrinterManager so that custom text, URLs, or UPI links are encoded into the QR code instead of the default invoice URL if a value is provided.
- 🟢 **FIXED (2026-07-25):** `BillingViewModel.checkout()` was gating USB print on `PrinterStatusMonitor.statuses` state. The monitor uses `hasPermission()` which is `false` for USB until a real connection open triggers the OS dialog — so USB always read as `OFFLINE`/`CONNECTING` and print was blocked before even attempting. Removed the pre-flight status check; both Save & Print and Reprint now call `PrinterManager` directly.
- 🟢 **FIXED (2026-07-25):** `PrinterStatusMonitor.startMonitoring()` had `while(isActive)` nested inside `collect{}` — each DB emit started a new infinite loop without cancelling the old one. Race between loops caused stale `CONNECTING` writes to overwrite fresh `CONNECTED` states (stuck "Connecting..."). Fixed by tracking a `pollJob` and cancelling it before starting a new polling cycle.
- 🟢 **FIXED (2026-07-25):** Printer auto-cut was cutting the receipt before the QR code was fully ejected. Added an extra paper feed (3 blank text lines) after the QR code is printed in `PrinterManager.kt`'s `printReceipt` function.
- ⚠️ Large number of one-off Python fix/patch scripts in the root (170+ files) — these are legacy migration scripts from earlier build sessions, not part of the production code
- ⚠️ `applicationId = "com.aswinsroy.ohpos"` but `namespace = "com.example"` — mixed naming
- ⚠️ Camera dependencies (camera2, core, lifecycle, view) are commented out — camera feature not active
- ⚠️ Navigation Compose is commented out — navigation is fully hand-rolled with `AnimatedVisibility`
- ⚠️ No `arc-music-build-plan.md` found in repository — global rule references this file but it does not exist; this repo is an **Android POS app (OHPOS)**, not an arc-music project

## Tech Stack Summary

| Layer | Technology |
|---|---|
| Language | Kotlin |
| UI Framework | Jetpack Compose (Material 3) |
| Architecture | MVVM (AndroidViewModel + StateFlow) |
| Database | Room 10 + SQLite |
| Preferences | DataStore (Preferences) |
| Printing | ESC/POS via `escpos-thermal-printer` lib |
| PDF | Android `PdfDocument` API |
| AI | Firebase AI (Gemini API) |
| Background Jobs | WorkManager |
| Image Loading | Coil |
| Networking | OkHttp + Retrofit + Moshi |
| Font | Google Sans (via Google Fonts provider) |
| Min SDK | 24 (Android 7.0) |
| Target SDK | 36 |
