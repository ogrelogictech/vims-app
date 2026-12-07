# VIMS — iOS app (native SwiftUI)

Native **iOS** build of VIMS Phase 1 (Vision Inspection Management Solutions), built screen-for-screen and
behavior-for-behavior against the client-approved prototype (`../index.html`, `../report.html`, `../screens/`).
Swift 5 language mode · SwiftUI + Observation · iOS 17.0+ · iPhone + iPad · Apple frameworks only (no packages).
The Android twin lives in `../android/` and is built separately.

## Open, build, run

```bash
open ios/VIMS.xcodeproj          # scheme: VIMS

# command line (from ios/)
xcodebuild -project VIMS.xcodeproj -scheme VIMS \
  -destination 'platform=iOS Simulator,name=iPhone 17' \
  -derivedDataPath build/DerivedData build

xcrun simctl install "iPhone 17" build/DerivedData/Build/Products/Debug-iphonesimulator/VIMS.app
xcrun simctl launch "iPhone 17" com.vims.app
```

### Which build is which (since 0.30.0)

| Build | App ID | How | Purchases |
|---|---|---|---|
| Debug | `com.vims.app` | scheme **VIMS**, Run | `VIMS.storekit` when Xcode runs it (test prices, no charge) |
| Team Release / Ad Hoc | `com.vims.app` | scheme **VIMS**, Product > Archive (`-configuration Release`) | No products unless App Store Connect has them for this ID, so the plans screen says it can't load |
| Store (TestFlight, App Store) | `com.vims.ios` (live as "V.I.M.S. – Vision Inspect", App Store id6831202358; store version numbers are set at submission, 1.1 = 0.40.0) | scheme **VIMS Store**, Product > Archive (`-scheme "VIMS Store" archive`) | App Store Connect products, sandbox in TestFlight |

The two app IDs can sit side by side on one phone; inspections do not move between them. Prices never come from this repo at
runtime: `VIMS.storekit` holds test values ($34.99, $384.99, $4.99) and is not in any app bundle.

Bundle id `com.vims.app` is a placeholder. In a Debug build, first launch creates the demo account (see below) and the
sign-in screen is prefilled with it (`jeremy@visionpropertyinspections.com` / `inspect2026`). A Release build does
neither (0.29.0). Other accounts come from
**Create account** (new company) or **Join a company with a code** — each starts with no inspections.

Cold launch plays the splash video, then Sign in (or Home when a session is saved).

### DEBUG screen jumper (review screenshots)

Debug builds accept launch arguments (see `VIMS/App/DebugLaunch.swift`), e.g.

```bash
xcrun simctl launch --terminate-running-process "iPhone 17" com.vims.app -screen summary
xcrun simctl launch --terminate-running-process "iPhone 17" com.vims.app -screen section -depth high
xcrun simctl launch --terminate-running-process "iPhone 17" com.vims.app -resetData -skipLogin -noSplash
```

`-screen` accepts: `login signup forgot join home splash wizard editWizard sections section drawer photos markup flag summary
report reportReady settings company instructions manage editSection plans inspectors subscribe subscribed billing
feedback reportBcc eula signupEula deleteAccount phase1 phase2 agreement agreementEditor inspectionAgreement`. Extras: `-step N` (wizard 1–4), `-depth high|standard|fast`,
`-section NAME`, `-inspection PREFIX|TYPE` (e.g. `Texas`, `"4 Point Inspection"`), `-generate` (with
`-screen reportReady`: regenerate the PDF first), `-group NAME` (Manage checklist), `-overview` (phase screens),
`-trialDaysLeft N`, `-resetData` (wipes the SwiftData store + files and recreates the demo account),
`-skipLogin` (signs in as the demo account), `-signInAs EMAIL`, `-mailSelfTest`, `-noSplash`, `-video` / `-noVideo` (the launch
video is skipped by default whenever `-screen` is given), `-validate` (submits the screen's form once so its
validation errors show), `-eulaVersion V` (pretend eula.json has version V → re-acceptance gate), `-eulaGate`
(show the gate even with `-screen`, which otherwise skips it), `-eulaStatus` (print each account's accepted
version), `-eulaSection N|footer` (viewer scroll), `-prefill EMAIL [-code CODE] [-agree]` (valid Create account /
Join details), `-activeSub` (read as subscribed, no store), `-profilePhotoSample` (profile photo from an
inspection photo), `-confirmDelete` (with `-screen deleteAccount`: type DELETE and submit), `-prefill EMAIL -password PW -validate`
on `-screen login` (try that sign-in), `-confirm PW` (signup confirm value), `-iaq fill|blank|legacy|overflow` (adds
Indoor Air Quality to the chosen inspection and marks it done: sample readings / no readings / pre-v1.7 answers /
long Report Information so the readings table breaks across pages).
None of this is compiled into Release builds. The prototype's yellow review/jump button is intentionally not a
user feature.

## Architecture

```
SwiftUI views ──► AppStore (@Observable, @MainActor)  ──► Repository (SwiftDataRepository + FileStore)
                     │  ├─ ChecklistConfig (shared JSON, loaded at launch)
                     │  ├─ ChecklistCatalog (JSON + admin overrides, checklist builder)
                     │  └─ Services: AuthService · SyncService (local stubs) · StoreKitSubscriptionService
                     └─ path: [Route]  ──► one NavigationStack (custom blue header, system bar hidden)
```

- **Navigation.** `Route` enum + `NavigationStack(path:)` in `RootView`. Root is Login or Home depending on the
  session. Every screen uses `Screen`, which draws the prototype header (`.apphdr`: back/menu left, title +
  subtitle, contextual Photos / Sections / Home actions right, plus the offline/sync badge when `features.sync` is on —
  off in Phase 1, see "Client round Oct 23–25"). Edge-swipe back is
  kept. The checklist drawer, photo markup viewer (full-screen cover), flag-a-finding bottom sheet, trial
  splash, and toast are overlays/modals.
- **Local database: SwiftData, scoped per user.** `Data/Repository.swift` (`SwiftDataRepository`, behind the
  `Repository` protocol) with the models in `Data/Store/Records.swift`, stored at
  `Library/Application Support/VIMS.store`:
  - `UserRecord` — id, email (unique, lowercased), name, companyID, salted PBKDF2-SHA256 password hash
    (`PasswordHasher`; TODO(backend): the Laravel API owns credentials), per-user settings.
  - `CompanyRecord` — id, join code (unique), profile (details, **logo file**, inspectors & roles, feedback email),
    subscription (plans & prices, per-inspector rate, trial, payment label), checklist customizations.
  - `InspectionRecord` — id, **userID**, companyID, scheduled date, and the inspection payload (wizard values,
    section list, status, answers, photo refs, findings, report info, sync flag).
  - Files live under `Documents/vims/` in owner folders: `users/<userID>/photos/<inspection>/…`,
    `users/<userID>/reports/<inspection>.pdf`, `companies/<companyID>/` (logo, agreement).
  - **Isolation:** after sign-in `AppStore.loadSession` loads only that user's inspections and their company's
    record; every fetch is filtered by `userID`, and a write is refused if the row belongs to someone else.
    Sign-out flushes, then clears everything in memory. Create account = new user + new company (owner/admin,
    fresh free look, no inspections); Join with code = the user is attached to that company (shared profile,
    logo, checklist, plans, inspectors) but still only sees their own inspections.
  - **Migration:** on the first launch of this build, an existing JSON store (`app.json` + `inspections/*.json`)
    is imported once into the demo user/company, its photos/reports/logo are moved into the owner folders, and
    the old files are kept in `Documents/vims/legacy-migrated/` (`Data/Store/Bootstrap.swift`).
  - Writes are debounced and flushed when the app backgrounds. Nothing needs a network.
- **Validation** (`Validation/Validation.swift`, one module implementing `docs/validation-rules.md`):
  `FieldKind` holds the while-typing filters/formatters (no leading or double spaces in any field, no spaces in
  email/password/URL, person-name characters, phone `(801) 555-0134`, join code `VIS-4827`, license/policy,
  digits for years/ZIP, decimals, price with 2 decimals, card grouping incl. Amex + brand, `MM/YY`, CVC 3/4);
  `Validator.error(for:rule:)` holds the on-submit checks (required, email regex, password ≥ 8 + confirm match,
  10-digit phone, join code exists, year 1800–now, > 0 numbers, −60…140 °F, http(s) URL with a host,
  $0.01–$9,999.99, Luhn + expiry not past/≤ 20 years + CVC, unique section/option/plan/inspector email).
  `FormErrors` keeps a form's inline errors: fields show them in c1 red text with a red border, clear them as
  soon as the value is valid, and `Screen(errors:)` scrolls to the first one. Typing goes through
  `FilteredTextField` (UITextField delegate), so formatting is applied per keystroke without dropping input.
  Covered: sign in, create account (Company name + Confirm password), forgot password, join, wizard (each step on
  Next; client name, address, date required), company profile + review URL, add inspector, subscribe card form,
  plan prices, feedback email, checklist editor (section name, questions, options), `num` checklist items.
- **Icons** are the prototype's own set (`shared/icons/icons.json`, 64 × 24-pt stroke paths), rendered by
  `Theme/ProtoIcons.swift` (`ProtoIcon("hdr-back")`, 2-pt round stroke, tinted) — header, group, settings rows,
  buttons, eye, camera, flag, stamps, chevrons. No SF Symbols remain in the UI.
- **Launch splash.** `Views/Shell/VideoSplash.swift` plays `shared/media/vims-splash.mp4` once, muted,
  **aspect-fit** (the whole 9:16 frame incl. the tagline is visible on every phone), tap to skip. The letterbox
  bands above/below are the video's own top/bottom edge colors, sampled from a frame at launch (defaults measured
  from the current file), so the frame blends in; on iPad (wider than 9:16, either orientation) the bands sit left and
  right of the frame, each a top-to-bottom gradient of that edge's colors. It always plays to the end (the safety
  timeout is the video's length + 3 s). With Reduce Motion on it shows the last frame for ~1 s.
- **Company identity vs. personal photo.** `CompanyLogoBadge` shows the company's logo (or initials) only in
  company contexts: Company profile and the PDF cover / page headers. Company profile → Upload/Change logo offers
  Take photo, Choose from library and Remove logo (`PhotoSourceDialog`; with no camera, Take photo opens the
  library). The **account avatar is the user's own profile photo** (`UserAvatar`, initials if none): tap it on
  the Settings account card → Take photo / Choose from library / Remove photo. Stored per user
  (`UserRecord.photoFile` → `users/<id>/profile-….jpg`, 512 px square JPEG) and shown in the Settings account
  card, the side-menu header and the Inspectors rows. TODO(backend): upload to the user's server profile.
- **EULA** (`shared/legal/eula.json`, bundled via the `SharedLegal` synchronized group; `Data/Legal/EULA.swift`,
  `Views/Legal/LegalViews.swift`). The text is rendered verbatim, never hardcoded. Create account and Join a
  company both require the checkbox "I have read and agree to the VIMS End User License Agreement, which governs
  the free trial and subscription." (the agreement name opens the viewer); submitting without it shows an inline
  error. The accepted `version` + `acceptedAt` are stored on the user (`UserRecord.eulaVersion/eulaAcceptedAt`;
  TODO(backend): send to the server). Whenever the signed-in user's accepted version differs from eula.json
  (a revised file, or an account from before this feature) a full-screen gate ("Updated license agreement" /
  "License agreement") shows the text with **I agree** and **Sign out**. Viewer: Settings → Legal → End User
  License Agreement ("Revised <revised>") — title, revised date, intro, numbered headings in brand-deep, all 14
  sections, footer.
- **Cancel subscription**: only in the Apple Account (Manage subscription opens the store's own screen). In-app cancel, undo and the
  refund text were removed in 0.30.0.
- **Delete account** (App Store 5.1.1(v)): Settings → Account → Delete account (red) → a screen listing what is
  deleted (the account, the user's inspections with photos and reports on this device; for a sole owner also the
  company) and a "Type DELETE to confirm" field; with an active store subscription, a note that deleting doesn't cancel it, with
  a Manage subscription button. An owner with other users on the
  company is blocked with "Make another admin the owner first" (Inspectors now has **Make owner** for admins,
  visible to the owner). A non-owner is removed from the company. Ends on Sign in. TODO(backend): server
  deletion request (within 10 working days per the EULA).
- **Sign out** always asks "Do you really want to sign out?" (Cancel / Sign out) — Settings, side menu and the
  EULA gate.
- **Form labels & required fields.** Every field label uses `FieldLabel` (IBM Plex Sans 13 semibold, ink-2); the
  uppercase mono section labels are unchanged. Fields whose validation rule is `.req` pass `required: true` and
  show a red " *" (wizard fields derive it from `WizardRules`); placeholder-only admin fields show the "*" inside
  the box. Create account, wizard step 1 and Subscribe show a "* Required" hint.
- **Sign-in errors** land on the right field: unknown email → Email ("No account found…"), wrong password →
  Password, bad format → that field; each clears when edited. Confirm password only checks "Passwords don't match".
- The app/data version line in Settings is shown in DEBUG builds only.
- **Status colors** (one palette, always with a label): inspections Done green / In progress blue / Queued amber /
  Scheduled gray; checklist sections Done green / In progress blue / Not started gray (pills in Sections
  overview and the drawer); sync badge Synced green / queued amber / Offline gray; subscription Active green /
  Trial and Cancelled amber.
- **Inspection date.** The wizard's date picker starts at today; editing an existing inspection allows its saved
  (possibly past) date.
- **VIMS platform-owner settings** (data v1.2). The feedback email and the **Report quality copy** (was "(BCC)" before Oct 30)
  (`support.reportBcc` default) are platform-level, not per company: stored once in SwiftData
  (`PlatformRecord` → `PlatformSettings`) and editable only by the platform owner. `Session.isPlatformOwner` is
  true only when the signed-in email is in the shared `support.platformOwners` list (data v1.5; see below —
  TODO(backend): the server sends this flag/role). Only those accounts see Settings → "Master admin" (was "VIMS owner" before Oct 28; Report quality copy with subtitle
  "On · sent by the VIMS server to address" / "Off", and Feedback & support); other companies' admins don't, and the routes show "Not
  available" if reached. The Report quality copy screen has the intro text (client Oct 30: the copy is sent separately by the VIMS
  server, never added to the inspector's email), "Send a quality copy of every emailed report" On/Off, the "Quality copy
  address" (email rule; required while On) and Save.
- **Emailing a report** (Report ready → Email to client, `Report/ReportMail.swift`): when Mail is set up,
  `MFMailComposeViewController` opens with To = client email (+ agent email), CC = the inspector, a subject/body and
  the PDF attached. **No Bcc** (client Oct 30: the phone's mail app showed the inspector a Bcc line to
  quality@vimsinspect.com): `ReportMailDraft.make` leaves `bcc` empty and `configure` never sets Bcc recipients. The
  report-quality copy is sent separately by the VIMS server (TODO(backend) in `ReportMailDraft.make`; until that send
  exists no quality copy goes out). Without Mail the share sheet opens instead (its note no longer mentions a copy).
  The simulator has no Mail account, so the composer wiring is checked with the DEBUG `-mailSelfTest` launch argument,
  which prints the draft (to / cc / bcc — always [] — / subject / attachment) and a `qualityCopy=` line to the console.
- **Home side menu** (`Views/Home/SideMenu.swift`): hamburger opens a left drawer with the user's profile photo, user,
  email and company; Inspections, New inspection, Settings, Company profile, How VIMS works, Help & feedback;
  master-admin-only Plans & pricing, Report quality copy, Feedback & support (client Oct 28); company-admin-only
  Manage checklist, Inspectors; Sign out. Scrim tap or swipe left closes it.
- **Adaptive layout.** Every screen scrolls within the safe areas (no fixed heights), SwiftUI handles keyboard
  avoidance, rows stack their status pill under the text at large Dynamic Type sizes, and Dynamic Type is
  supported up to XXXL. Checked on iPhone SE (3rd gen), iPhone 17 and iPhone 17 Pro Max.
- **Data-driven checklist.** Every section, item, option, photo category, report number, wizard field/chip,
  builder rule, finding category + tagline, quick comment, cover option, and plan comes from
  `shared/data/vims-checklists.json`. Nothing checklist-related is hardcoded.
  - Wizard steps 1–2 render `wizard.step1/step2` in order; steps 3–4 render `exteriorOptions`,
    `roomCounts`, `roomOptions`, `utilityOptions`, `testOptions`. Defaults from `wizard.defaults`;
    `structureSideEffects`, Component sub-chips, Multi-Unit unit mix, and Stories "Other" text box are honored.
  - `ChecklistCatalog.buildGroups` implements `checklistBuilder` (`phaseTypes` for Phase 1 Foundation /
    Phase 2 Pre-Dry Wall; `standardLayout` with `always`, `optional`, `order` tokens `Name?` / `Name×count`,
    the Utility & Function sub-group, and admin custom sections appended to their group).
  - Section entry follows `depthRules`: High Detail uses `itemsHigh`/`photoCategoriesHigh` when present, else
    Standard items with a "Detail / measurement" box; Fast Entry shows "Items reviewed" chips. Answers are keyed
    by sub-header + question so they survive admin reordering.
  - Report order uses each section's `number` (then natural name order, so Bathroom 2 < Bathroom 10).
- **Inspection types with their own forms (data v1.1).** `Texas` (TREC REI 7-6) and `4 Point Inspection` build
  from `checklistBuilder.phaseTypes`. Sections with `"form"` ignore the checklist depth (always `items`), show the
  `formLabels[form]` badge and no Overall condition row; `"photosOnly"` sections (Texas — Pictures, 4-Point —
  Pictures) open straight on their photo screen, whose primary button marks them done and continues to Summary,
  or to the report when the layout has no Summary (4 Point hides "Review summary" and "Flag a finding").
  Step 1 of the wizard has the JSON `Inspector License #` field (prefilled from Company profile → License #) and
  renders `wizard.typeFields` under the type chips (sponsor + sponsor TREC license # for Texas; insured /
  applicant + application / policy # for 4 Point), stored in the inspection's `fields` by `key`.
- **Admin edits** (Manage checklist) are stored as overrides of the JSON section definitions plus custom
  sections per group; they apply to inspections built afterward. Both Standard and High Detail item lists are
  editable.
- **Report PDF.** `Report/ReportRenderer.swift` renders US-Letter pages with `UIGraphicsPDFRenderer`, following
  `report.html`: branded cover (company logo/company block, client, address, date, agent, inspector, property
  photo, chosen cover color/theme/style), Property Information, Beginning Notes, one data page per completed
  section (sub-section bands, answered lines, overall condition, comments, findings), photo pages (category
  captions, comments, concern/category tags), and the categorized Summary of Findings with taglines. Shared via
  `ShareLink`, previewed with PDFKit. Every cover prints "License #" beside the inspector's name. Page structure
  follows `reportLayouts` (`Report/ReportForms.swift`, matching `report.html?type=texas|4point`):
  - **Texas:** cover titled "Property Inspection Report" → TREC form page (client, date, address, inspector + TREC
    license #, sponsor + TREC license #, promulgated text) → one checklist page per system with I / NI / NP / D
    boxes, fields and "Comments:" → Pictures → Summary. Every page after the cover carries the REI 7-6 footer and
    "Page X of Y" (the PDF is rendered twice to know the total).
  - **4 Point:** cover titled "4-Point Inspection Report" (insured / applicant, application / policy #, address,
    actual year built, date inspected, inspector + license #) → gray-banded form boxes with checkboxes for
    Electrical, HVAC, Plumbing, Roof, additional comments and the certification block → Pictures, 6 per page in
    3 columns. No summary.
- **Fonts.** Archivo, IBM Plex Sans, IBM Plex Mono from `shared/fonts`, registered at launch with
  `CTFontManagerRegisterFontsForURL` (named instances of the variable fonts are addressed by PostScript name).
- **Locale.** Money, numbers and dates use `Locale(identifier: "en_US")` explicitly (`Fmt` in `Theme.swift`),
  so an Indian-region simulator/device still shows `$34.95` and `Sep 28, 2026`. Light appearance is forced.

## iPad

Universal app (`TARGETED_DEVICE_FAMILY = 1,2`). iPhone stays portrait-only; iPad supports all four orientations
(`INFOPLIST_KEY_UISupportedInterfaceOrientations_iPad`), so it qualifies for multitasking / windowed apps. The iPhone
layout is unchanged; iPad-only behavior lives in `Views/Shell/Adaptive.swift`:

- **Readable column.** In regular width, `Screen`'s scrolling content (and the wizard, sign-in, EULA gate, markup tool
  panel) is a centered column, 740 pt max (560 pt for sign-in / create account / join / reset password). Headers and
  bars stay full width. The Photos screen uses 1100 pt and shows each photo slot as a card, 2–3 across.
- **Landscape (wide windows, Oct 12).** When the window is at least 1100 pt wide (11"/13" and mini in landscape) the
  column grows to 80 % of the window, capped at 1080 pt (forms 680, documents 900; `PadLayout.columnWidth`, window
  width from `measuresWindowWidth()` at the root, `WideLayout` to ask), and screens use two columns where it helps:
  sign-in is a blue brand panel beside the form; the EULA gate keeps the agreement at a reading width with I agree /
  Sign out in a side panel; Home lists inspections beside the counts and actions; the wizard puts fields two per row
  (Client name | phone, email | address, State | agent name, agent email | license #, Date | Time, the two notes) and
  step 2's numbers four per row; Sections shows the groups beside progress and the report buttons; checklist lines
  sit two per row (each row as tall as its taller card; header bands and air readings stay full width); Summary shows
  the three categories side by side; Generate report puts the cover beside the contents; Settings and Inspectors
  split into two columns. Portrait (≤ 1032 pt) and iPhone are unchanged.
- **Documents full screen.** Report preview, the generated PDF and state documents open as a full-screen cover
  (`documentCover`) instead of a form sheet; pages fit the width (re-fitted on rotation) and pinch-zoom to 5×.
- **Pickers.** The quick-comment list (photo markup, flag a finding) is a popover hanging off its field on iPad and a
  titled sheet on iPhone; both show every comment in full, wrapped, with a checkmark on the current one. The State
  picker is a form-sized sheet on iPad (Cancel, focused search field, list — 6 rows above the landscape keyboard on
  13", 8+ in portrait), the full-height sheet on iPhone. Confirmation dialogs (Add a photo,
  delete inspection, profile photo, remove section, use VIMS agreement) are attached to their control so the iPad
  popover points at it. Flag a finding is one full-height form sheet; the photo library picker is page-sized.
- **Share sheets.** Every `UIActivityViewController` goes through `ShareSheet.present(_:from:)` with a
  `PopoverAnchor` on the tapped button (report email fallback, state-document send fallback, agreement download), so
  it never presents without a popover source (which crashes on iPad). Mail composer and `ShareLink` are system-managed.
- **Camera.** No camera (iPad simulator) → Add opens the photo library; the profile photo / logo dialog says so.
- DEBUG review flags: `-openPicker` (wizard), `-openComment` (markup), `-openPreview` / `-openShare` (reportReady,
  agreement). `-landscape` / `-portrait` request a rotation, but iPadOS 26's windowed mode refuses programmatic
  rotation. Use the **VIMSUITests** target instead (below), which rotates the device for real.
  Screenshots: `screenshots/ipad/{mini,13in}-*.png`, `screenshots/oct12-ipad-*.png`.
- **Review screenshots in any orientation** (`VIMSUITests/ReviewScreenshots.swift`, shared scheme `VIMS`): a UI test
  that reads a JSON plan, launches the app with DEBUG arguments per shot, sets `XCUIDevice.shared.orientation`,
  optionally taps / types, and writes `<out>/<name>.png` (also attached to the result):

  ```bash
  # plan.json: {"out": "/abs/dir", "shots": [{"name": "13in-land-home", "orientation": "landscape",
  #             "args": ["-skipLogin", "-screen", "home", "-noSplash"], "wait": 2.5, "steps": [{"tapAt": [0.5, 0.3]}]}]}
  xcodebuild -project VIMS.xcodeproj -scheme VIMS -destination 'platform=iOS Simulator,name=iPad Pro 13-inch (M5)' \
    -derivedDataPath build/DerivedData build-for-testing
  TEST_RUNNER_VIMS_SHOT_PLAN=/abs/plan.json xcodebuild -project VIMS.xcodeproj -scheme VIMS \
    -destination 'platform=iOS Simulator,name=iPad Pro 13-inch (M5)' -derivedDataPath build/DerivedData \
    test-without-building -only-testing:VIMSUITests/ReviewScreenshots/testPlan
  ```

  Without the variable the test is skipped. Steps: `tap` (label / identifier), `tapAt` ([x, y] fractions), `type`,
  `swipeUp` / `swipeDown`, `wait`, `shot`.

## Inspection agreement: download + company edit

- **Download** (every user): the share button in the viewer's header renders exactly what the viewer shows (title, form
  lines, body, the disclosures shown, closing; `{companyName}` filled — or the company's edited text) into a paginated
  US Letter PDF, `Inspection-Agreement-<Company-Name>.pdf`, footer "<Company> · Inspection Agreement · Page x of n"
  (`Report/AgreementPDF.swift`, content model `Data/Legal/AgreementContent.swift`), and opens the share sheet
  ("Share agreement": Save to Files, Mail, AirDrop, Print). An uploaded agreement keeps its Quick Look share.
- **Edit** — *replaced by the block editor on Oct 13, see "QA round Oct 13" below; the original plain-text design follows.*
  (company admins, same permission as upload): the card's **Edit** opens "Edit agreement"
  (`AgreementEditorView`, route `.agreementEditor`): the agreement's **form block is locked** (Oct 12) — shown read-only
  above the editor, boxed like the viewer ("Form fields · Locked") — and a plain-text editor prefilled with the VIMS
  agreement's wording (title, blank-line paragraphs, "• " bullets, the disclosures heading then "State: text" per state, closing; company
  name filled) or the company's earlier edit. Save validates (not blank, ≤ 100,000 characters, counter shown; "No
  changes to save" when unchanged); back / Cancel with changes asks "Discard changes?". Stored on the company as
  `CompanyProfile.agreementText` + `agreementEditedAt` (SwiftData, with the rest of the profile; TODO(backend) sync).
  The VIMS agreement itself never changes.
- **Which agreement is in use** (`AppStore.agreementInUse`): saving an edit replaces an uploaded file; uploading clears
  the edit; **Use VIMS agreement** clears both (asks "Use the VIMS agreement?" first when an edit would be deleted).
  Card: "VIMS agreement · All 50 states · in use · View · Edit" / "Edited VIMS agreement · Your edited version · in
  use · View · Edit · Use VIMS agreement" / uploaded as before. Non-admins see View only (no Edit / Upload).
- **Viewer** with an edited version: "Your company's edited version of the VIMS agreement.", then the text (a paragraph
  per blank-line block, "• " lines as bullets, a short first line as the title). From the wizard it shows the full
  edited text (it can't be filtered by state), and the wizard line reads "View (your company's edited version)".
- DEBUG: `-screen agreementEditor [-validate]`, `-editedAgreement`, `-legacyEditedAgreement`, `-agreementStatus`,
  `-agreementScroll card` (Company profile).
  Screenshots: `screenshots/32-*.png` – `36-*.png`.

## Folder map

```
ios/
  VIMS.xcodeproj           file-system-synchronized groups: VIMS/, ../shared/data, ../shared/fonts,
                           ../shared/media (splash video), ../shared/icons (README.md excluded),
                           ../shared/legal, ../shared/covers (report cover theme artwork)
  VIMS-Info.plist          partial Info.plist merged into the generated one (white status bar text, launch color)
  VIMS/
    App/        VIMSApp.swift (entry, RootView, routes), AppStore.swift (state + actions), DebugLaunch.swift
    Data/       ChecklistConfig.swift (JSON models + loader), Models.swift (domain), Checklist.swift
                (catalog + builder + answer keys), Repository.swift (Repository protocol, SwiftDataRepository,
                FileStore, image cache), DemoSeed.swift
      Store/    Records.swift (SwiftData models + password hashing), Bootstrap.swift (demo account, new
                company, one-time JSON migration), DeviceTrial.swift (one free trial per device, Keychain)
    Validation/ Validation.swift (rules, filters, FormErrors), FilteredTextField.swift
    Services/   Services.swift (Auth / Sync stubs, connectivity), StoreKitService.swift (StoreKit 2 subscriptions, report credits,
                DeviceVault Keychain store, master admin code)
    Report/     ReportRenderer.swift (report data + standard PDF pages), ReportForms.swift (Texas TREC + 4-Point pages)
    Theme/      Theme.swift (tokens, fonts, formatting), ProtoIcons.swift (prototype icon renderer),
                Components.swift (chips, buttons, cards, fields…)
    Views/      Shell (header/Screen, video splash, logo badge), Auth, Home (list, side menu, trial splash),
                Inspection (wizard, sections,
                section entry, photos + markup, summary, report), Settings (settings, company, help,
                admin: checklist editor, plans, inspectors, subscribe, billing, feedback)
    Assets.xcassets  AppIcon (from vims-logo.png on white), VimsLogo, AccentColor (#2F5EC9), LaunchBackground
  screenshots/  NN-name.png matching ../screens numbering (31-texas-*, 32-fourpoint-* for the v1.1 types);
                pdf/ holds generated sample reports + page renders (pdf-*, texas-*, fourpoint-*);
                qa-*.png are the QA fix-round checks (splash, validation, icons, menu, sizes, logo, isolation)
```

## Backend stubs — `TODO(backend)`

All in `VIMS/Services/Services.swift`, behind protocols so a Laravel implementation can be swapped in:

| Protocol | Stub | Phase 1 behavior |
|---|---|---|
| `AuthService` | `LocalAuthService` | local User table in SwiftData: sign in checks the email + salted PBKDF2 hash; register creates the user (Create account also creates a company; Join attaches to the company with that code); Reset password confirms with the device's own passcode (`DeviceOwnerCheck`) and writes a new salt + hash |
| (no protocol) | `StoreKitSubscriptionService` | real StoreKit 2, no server: see "iOS 0.30.0". |
| `SyncService` | `LocalSyncService` | Phase 2 only: with `features.sync` false (data v1.10) it never runs and no sync UI shows. With it on, "Sync now" marks pending inspections synced; auto-sync toggle is stored only |

Also pending backend work: sending the report/receipts by email server-side, role enforcement (admin screens are
hidden for non-admins in the UI only), and pulling checklist/plan changes from the web portal (Phase 2).

## Demo seed (easy to remove)

`VIMS/Data/DemoSeed.swift` + `Data/Store/Bootstrap.swift` create, on first launch of a **Debug** build only, the **demo account**
`jeremy@visionpropertyinspections.com` / `inspect2026` and its company "Vision Property Inspections" (code
VIS-4827, VIMS logo, free look with 10 days left) with four inspections owned by that user — 1428 Ridgeline Dr
(in progress, sample findings, placeholder photos), 82 Canyon Crest #4 (report generated, waiting to sync),
210 Willow Park, Lot 17 (scheduled), 640 Harrison Blvd (yesterday, report sent). The demo data belongs only to
that account; new accounts start empty. `DemoSeed.enabled` is `#if DEBUG` since 0.29.0: Release creates no demo account
and shows empty sign-in fields. An install that already has the demo account keeps it in Release, with its inspections and
password (the row and its hash are in the store). The legacy JSON migration uses `DemoSeed.accountPassword`, which doesn't
depend on `enabled`. Delete the app (or launch with `-resetData` in Debug) to reseed a Debug build.

## Not in Phase 1

Client-payment screens (Collect payment / Payment received, prototype screens 31–32) and every "Collect
payment" button are a confirmed add-on and are not built. The report therefore has no invoice page.

## State rules, state documents, CC inspector (shared data v1.3)

- **State field:** wizard step 1 has a required **State** (from `shared/data/vims-checklists.json` → `states`) right after Inspection address. It is saved on the inspection and shown with the address.
- **`stateRules`** (same JSON; behavior described in its `_about`):
  - **TX:** auto-selects the **Texas** (TREC) inspection type. If the state changes away while the type is still the automatic one, it reverts to Real Estate Sale.
  - **OK:** the `summaryDisclosure` is a permanent entry at the top of the Summary screen and page 1 of the PDF summary.
  - **OR:** the `coverNotice` prints on the PDF cover under the ownership notice, in every layout.
  - **OR / LA `docs`:** the state documents (`shared/legal/state/*.pdf`) are listed in step 1 with **View** and **Send to client**. A required checkbox, "Provided to the client with the inspection agreement," blocks **Next**, and the acknowledgment is stored with a timestamp.
  - **Adding a state:** edit `stateRules` in the shared JSON. No code changes are needed.
- **Emailed reports** go To the client and agent, with **CC to the signed-in inspector** (archive copy). No Bcc since client Oct 30: the platform report-quality copy is sent by the VIMS server (TODO(backend)).
- **EULA** `version` 2026-10-03 adds clause 3.4 (Licensing). Users who accepted an older version see the re-accept gate once.

## Inspection agreement + send-to-agent (shared data v1.4)

- **VIMS default agreement** (`shared/legal/inspection-agreement.json`, bundled by the `SharedLegal` group; `Data/Legal/InspectionAgreement.swift`). Rendered verbatim; `{companyName}` is filled with the signed-in company's name. No in-app e-signature in Phase 1.
- **Company profile → Inspection agreement:** "VIMS agreement · All 50 states · in use · View" with **Upload your own** (file importer, PDF/Word). After an upload the card shows the file name, "Your agreement · in use · **Use VIMS agreement**" (reverts and deletes the stored file) and **Replace**. Stored per company (`CompanyProfile.agreementFile/agreementName`, `companies/<id>/`).
- **Viewer** (`Views/Legal/AgreementViews.swift`, route `.agreement(state:)`, title "Inspection agreement"): title, header form lines in a boxed mono block, body paragraphs/bullets, "State Specific required disclosures." and closing. From Company profile it lists all 20 states; from the wizard only the inspection's state, with "Showing <State> only. The full agreement lists 20 states." or "No additional disclosures for <State>." When the company uses its own file, a note says so (VIMS text shown for reference) with **Open your agreement** (Quick Look).
- **Wizard step 1:** "Inspection agreement: View (shows the selected state's section)" under the State notes (moved to step 4 in 0.31.0), and **Send the report to the real estate agent** under Real estate agent email (on by default; reset to `stateRules[state].agentCopyDefault` when the state changes — off for NH, whose note shows under it). Stored as `Inspection.sendToAgent` (nil on older inspections = on).
- **Emailed reports:** with send-to-agent off, To = client only (CC inspector unchanged; no Bcc); the Report ready note says "client only".
- DEBUG: `-screen agreement [-agreementState XX] [-agreementScroll disclosures]`, `-ownAgreement NAME` (bundled NAME.pdf through the same upload path), `-useVimsAgreement`, `-agreementStatus`, `-wizScroll sendToAgent|agreementLine`; `-mailSelfTest` also prints the NH/UT recipient check. Screenshots: `screenshots/qa-12x-*.png`.

## Client round Oct 9 (shared data v1.5)

- **VIMS owners** — `PlatformOwner` (Data/Models.swift) reads `support.platformOwners` (currently
  `masteradmin@vimsinspect.com` and `admin@vimsinspect.com`, data v1.9.2), trimmed and case-insensitive; several addresses are allowed so the client always
  has two system admins. No password is stored or seeded: the owner creates an account (or signs in) with that email
  and their own password, and Settings then shows "VIMS owner" (Report quality copy, Feedback & support). The demo
  account jeremy@visionpropertyinspections.com is still the demo company's owner/admin but no longer a platform owner.
  TODO(backend): the server owns the list.
- **Concerns dialog** — on a Standard / High Detail checklist, newly selecting an item's "Concerns" / "Concern" opens
  the Flag-a-finding sheet titled "Concern: <item>" (same categories, quick comment, validation and iPad sizing).
  Add finding saves "<item>: <description>" for the section (`Finding.item` keeps the item), so it shows in Summary and
  the PDF; Cancel just closes (the option stays selected); deselecting never deletes a finding. Hidden, like the
  flag button, on layouts without a Summary (4 Point).
- **Wizard Return / Next** — step text fields chain with Next / Done. Return on Inspection address drops its keyboard
  and opens the State picker with its search field focused (iPhone sheet / iPad popover); typing a name or a 2-letter
  code ranks that state first and Return picks it; a pick moves on to the agent name. Required State + state rules
  unchanged. Typing the client email never touches the address (each field has its own binding).
- **Report cover** — fixed a stale binding: picking a theme category wrote the category, then its first image from an
  old snapshot, reverting the category. The picker now writes one value and reads the live inspection; the PDF cover
  and the saved inspection use the chosen color / theme / style.
- **Wording** — Fast Entry and the report row say "Items reviewed" (stored as `SectionAnswers.present`).
- **Data v1.5** (no code change): Water Feature multi-select (Landscaping / Condo High Detail), Driveway / Parking Lot
  "Slope" + "Incline / Decline" + "Cracked / Buckling", Bushes order, Water Heater "Pilot Light".
- Screenshots: `screenshots/oct9-*`.

### Report covers from the client's designs (shared data v1.6)

- **PDF cover** (`Writer.cover()` in `Report/ReportRenderer.swift`) follows `covers.layout` (inches on US Letter) and
  `report.html` `coverPage()`: page box with **Framed** (light fill, 0.75pt black border, soft `deep` glow),
  **Shaded** (light 0–18% → mid 56% → deep 83–100%, top to bottom) or **Solid** fill; logo top-left; company block
  top-right; title (Inspection Report / Property Inspection Report / 4-Point Inspection Report); bold Times New Roman
  labels with values on underlines (4-Point keeps its own rows, with slightly tighter gaps so they end above the
  photo); the property photo aspect-filled in a 1.25pt box, or an empty box with "Picture of Property."; the
  ownership footer (+ the Oregon `coverNotice`). The theme artwork (`covers.themeArt`, `shared/covers/*.webp`, a
  new synchronized group `SharedCovers`) is drawn at its rect over the page and photo, clipped to the page box.
  The footer wraps beside the art's **visible pixels** in the footer band (the larger free side), and its text is
  drawn in front so wide art (Fall) never hides it, as on the client's Fall and 4th of July covers.
- **Cover picker**: the preview swatch shows the chosen artwork in its corner (bottom-left for left-hand art such as
  4th of July), like the prototype's `.coverprev`; Theme → Image options show a small thumbnail of each artwork.
- DEBUG: `-cover "Color|Category|Option|Style"` sets the inspection's cover (e.g. with `-screen reportReady -generate`).
- Screenshots: `screenshots/oct9-cover-*.png` (client Word cover / prototype / iOS PDF page 1 side by side;
  picker; iPad preview). The client replaced the watermarked Summer, Christmas and Spring artwork (`themeArtNote`).

## Deleting inspections (client feedback Oct 11)

A tester couldn't find a way to delete current or old inspections to free device storage (only a hidden long-press
menu existed). Now (`Views/Inspection/DeleteInspection.swift`):

- **Home**: every inspection row has a visible **⋯** button (44 pt, VoiceOver "More options for <address>") with
  **Save or share report** (only when the report PDF exists → share sheet with "Inspection Report - <address>.pdf":
  Save to Files, Mail, AirDrop…) and **Delete inspection**. Long-press on the row shows the same items.
- **Inside an inspection**: a red ghost **Delete inspection** button at the bottom of the Sections overview (under
  Generate report) and on Report ready (under Back to inspections). Deleting from inside returns to Home first.
- **One confirmation everywhere** (centered alert since team QA Oct 22): "Delete this inspection?" — "This removes the
  checklist, photos and report for <address> from this device. Some states require keeping reports for 3–5 years."
  **Save report first** (only with a report; opens the share sheet and keeps the inspection), **Delete**
  (destructive), **Cancel**. Toast "Inspection deleted".
- `AppStore.deleteInspection` removes the record, the photos folder, the report PDF and the share-sheet copy, and
  cancels any pending debounced save (which could otherwise write the record back). Only the signed-in owner's
  inspections are listed and the repository re-checks the owner. TODO(backend): once the VIMS server is live,
  reports are retained server-side (reports 3 years, agreements 5 years), so deleting only frees device space.
- Screenshots: `screenshots/oct11-delete-*.png` (iPhone 17 01–10, 19; iPad mini 11–18).

## Indoor Air Quality readings (client update Oct 12, shared data v1.7)

- **Data**: new item type `airReading` (`ItemDef` gains `code`, `unit`, `reference`, `action`; `ItemKind.airReading`)
  and the section-level `airQuality` block (`AirQualityDef`: legend, ratings, column heads, action prefix).
- **Answer**: the optional "Level measured" lives in `SectionAnswers.text[key]`, the 1–6 rating in `choices[key]`
  (no schema change, older saves decode as before). Pre-v1.7 IAQ answers (single choice "1 Good" / "2"… under the
  old question keys) are moved onto the matching reading's rating by pollutant code when the section is opened or
  the report is built (`SectionAnswers.migratingLegacyAirRatings`); anything that doesn't map is left alone.
- **Entry** (`AirReadingInput` in `SectionEntryView.swift`): question, decimal-keypad "Level (unit)" field with the
  unit pill (optional; validated on Save as a number, 0 or more — new `FieldKind.reading`), "Air quality rating"
  with six 44 pt rating buttons (tap again to deselect; the caption shows e.g. "· 3 Mild"), then the reference
  and "Corrective action if needed — …" in small secondary text. iPhone stacks level over rating; iPad puts them
  side by side. Fast Entry's "Items reviewed" chips list the readings as before. Manage checklist labels these
  items "Air reading".
- **PDF** (`AirQualityTable` + `Writer.airQuality` in `ReportRenderer.swift`, report.html page 7): legend top-right,
  "Level Measured" / "Air Quality Rating" heads, one row per reading — "**CODE** – name" | level + unit on an
  underline (blank underline when not measured) | bold rating (blank when none) — with the reference (left) and
  corrective action (right) under it. Every reading prints, filled or not, like the client's form. High Detail's
  Report Information lines print above the table. Rows never split; after a page break the column heads repeat.
  Overall condition, comments, findings and the photo pages follow as usual. Fast Entry keeps its "Items reviewed" line.
- Screenshots: `screenshots/oct12-iaq-*.png` (1–2 iPhone entry, 3 Standard PDF page, 4 High Detail PDF page,
  5 table across a page break, 6 PDF from migrated pre-v1.7 answers, 7 migrated entry + Fast Entry,
  8 iPad High Detail entry, 9 level validation).

## QA round Oct 12 (iPad Pro 13" + iPhone 17)

1. **iPad landscape.** Wide windows get a wider column and two-column layouts (see iPad → Landscape). Portrait,
   iPad mini portrait and iPhone are unchanged. Verified with the new UI-test screenshot harness in real landscape
   on the 13" and the mini.
2. **State picker on iPad** is a form-sized sheet (`presentationSizing(.form)` on iOS 18+, the default iPad form
   sheet on iOS 17) with its own Cancel / title bar, focused search field and the list; with the keyboard up the
   13" shows the search field and 6 states in landscape, 8+ in portrait. iPhone unchanged.
3. **Quick comments show in full.** `QuickCommentMenu` (photo markup "Comment", Flag a finding / Concern "Quick
   comment") opens a list of all eight comments, wrapped, checkmark on the current one: a titled sheet on iPhone
   (the system menu truncated "Item to monitor, if condition deteriorates contact a qualified profe…"), the popover
   on iPad. Picking fills the field as before; the field itself now wraps a long pick (up to 3 lines).
4. **Date / time checklist items** (shared v1.7.1: IAQ High Detail Date → `date`, Time → `time`; Termite "Date of
   inspection" and Wind Mitigation "Inspection date" → `date`). `ItemKind.date/.time` render `OptionalDateField`:
   the value in the same gray pill as the wizard's Date / Time; one tap anywhere on the field opens the calendar
   (or the time wheels) in a popover anchored to the field — no keyboard — and fills today / now like the wizard;
   × clears. Stored like the wizard ("yyyy-MM-dd", "HH:mm"); the PDF prints "October 12, 2026" / "10:15 AM".
   Answers typed when these were text fields ("October 12, 2026", "10/12/26", "10:15 AM"…) are still read
   (`Fmt.answerDate` / `answerTime`), and anything unreadable prints as typed.
5. **Inspection agreement form block locked.** "Edit agreement" shows the agreement's form lines (`formLines`:
   Clients Name ____, Phone #, …, the ☐ lines, fees) read-only above the editor; only the wording (title, body, state
   disclosures, closing) is editable. `AgreementContent.edited(_:company:form:)` always puts the locked block right
   after the title, so the viewer and the PDF show it unchanged. Text saved before the lock that still holds form
   lines (possibly with field names deleted) is cleaned on display, in the PDF and in the editor
   (`AgreementContent.strippingFormLines`), so the block never shows twice. No fill-in or tappable boxes (e-sign
   add-on, deferred).
6. **Updated splash video** (6.6 s, 720×1280, 50 fps): plays to its end (verified: ended at 6.58 of 6.58 s on
   iPhone 17 and iPad Pro 13"; the old fixed 8 s safety timer was replaced by the video's length + 3 s, since the
   first frame can take ~1 s on a cold launch), fits, and the edge bands blend: above/below on iPhone, left/right
   (gradient) on iPad in both orientations. Default edge colors re-measured from the new file.

Screenshots: `screenshots/oct12-*.png` — `ipad-01…18` 13" (landscape 01–13, portrait 14–18), `ipad-19…26` iPad mini
(landscape 19–22, portrait 23–26), `state-01…04`, `comment-01…04`, `date-01…05` (05 = the IAQ PDF page),
`agreement-01…04` (04 = the PDF from a pre-lock edit, form block once), `iphone-01…04` (unchanged iPhone screens),
`splash-01…04`.

## QA round Oct 13 (team QA, iPhone 17)

- **Numbers** (`Validation.swift`, docs "Number limits"): one parser, `Validator.number`, reads every number ignoring grouping
  commas, spaces and a leading `$` (valuation, sq ft, lot size, `num` items, IAQ levels, plan prices, the PDF's Property
  Information). Root cause of "450,000 → Enter a number greater than 0": the demo seed stores `"450,000"` and the check
  used `Double(v)`. `FieldKind.number(NumberLimits)` replaces `.decimal` / `.reading`: sq ft 1 – 100,000 and valuation
  1 – 100,000,000 (both may show commas), lot size 0.01 – 10,000, checklist `num` items 0 – 99,999 (counts — "Number of …"
  room counts only: kitchens / bathrooms / half baths / bedrooms / stories / hallways / rooms / living / family / dining / garages,
  Android's regex — 0 – 20), IAQ level 0 – 99,999. Typing filters to digits + one `.`; a value above the max
  shows "Enter a number up to <max>" immediately (`FormErrors.liveLimit`, no submit needed). Steppers use
  `StepperLimits`: room counts and unit mix 0 – 20, Inspector seats 1 – 50 and never below the current team (people with an
  email; − only removes open seats added with +); − / + are disabled (not just dimmed) at the
  ends. Text items such as "System number" stay free text.
- **No auto-selection** (`TextSelection` in `FilteredTextField.swift`, installed at launch): when any UITextField /
  UITextView (incl. SwiftUI TextField / TextEditor) begins editing with its whole text selected, the selection collapses
  to a caret at the end; a tap keeps its tap point. The iOS code had no select-all of its own; this guards the
  programmatic-focus / Return-chain paths app-wide.
- **Edit agreement = block editor** (`AgreementEditorView`, `AgreementContent` + `EditedAgreement`): the agreement is listed
  as the viewer's blocks (title, form, paragraphs, bullets, disclosures heading, each state's disclosure, closing). The
  form block and every block containing `___` blanks or ☐ boxes ("THIS AGREEMENT is entered into on ____ …", agent / client
  name and signature lines, "NO Report to Real Estate Agent ☐") are **Locked** (read-only, tag, no delete). Every other
  block is a multi-line text box with **+** (add a paragraph after it; after the title it lands below the form) and trash
  (asks "Delete this paragraph?"; the title has none — it can't be deleted); **Add paragraph** at the end. Save refuses
  blank blocks (each highlighted: "Enter a title" / "Enter text or delete this block"), checks ≤ 100,000 characters, and
  stores JSON
  `{"format":"vims-agreement-blocks","v":1,"blocks":[{"t":"title|p|li|h|state","text":…,"state":…,"lead":…,"locked":…}]}` (Android's schema) in
  `CompanyProfile.agreementText` (the form block isn't stored: its lines come from the VIMS agreement, always under the title). Plain-text
  edits saved by earlier builds still load (parsed into blocks, old form lines dropped). Viewer and PDF render the stored
  blocks; Use VIMS agreement still resets. No fill-in / tappable checkboxes (deferred e-sign add-on).
- **Manage checklist:** the item trash asks "Delete this item?" / "“<question>” and its options will be removed from new
  inspections." (Delete / Cancel), anchored to the button on iPad. Removing a custom section already asked.
- **How VIMS works:** "Need a hand? Contact VIMS support" and the support address as a link — the platform owner's Feedback &
  support email (`PlatformSettings.feedbackEmail`, default `support.feedbackEmail` = support@vimsinspect.com since data
  v1.9.2; blank falls back to that default). Mail composer when Mail is set up, else `mailto:`, else the address is copied with a
  toast; long-press → Copy email address.
- **Plans & pricing:** trash on each plan card → "Delete this plan?" (anchored on iPad). The last plan can't be deleted;
  a company on the deleted plan moves to the first remaining one (`AppStore.deletePlan`, stored with the subscription
  like a price edit). "Additional inspector" is a rate setting and has no delete.
- **Billing ZIP / postal code:** letters, digits, space, `-`, uppercased, max 10; valid at 3 – 10 characters (84015,
  84015-1234, K1A 0B1, SW1A 1AA); default keyboard.
- **Ownership:** only the current owner can transfer it — "Make owner" on every other teammate with an email (incl. the
  previous owner), after "Make <name> the owner? You'll stay an admin. Only the new owner can transfer ownership again."
  The new owner becomes an admin. Your own row has no Make admin / Remove / Make owner. A non-owner admin sees "Only the owner can transfer ownership." on the owner's row and
  has no way to take ownership.
- DEBUG: `-screen editWizard [-step N]` (the wizard editing an existing inspection), `-teamAccount EMAIL` (a second
  account, Sam Rivera / inspect2026, on the demo company; then `-signInAs EMAIL`), `-agreementScroll first|last|N` in the
  agreement editor, `-editedAgreement` now saves the block format. UI-test plans gained `tapField` (a text field by label
  or placeholder). Screenshots: `screenshots/oct13-*.png` (iPhone 17; `oct13-ipad-*` on iPad Pro 13", portrait).

## Client round Oct 16 (finding line, photo markup, report scroll bar, cover footer)

- **One finding line everywhere:** the Summary screen and the PDF's Summary of Findings both read
  **Section** — custom comment — quick comment (empty parts dropped, no dangling dashes); the PDF keeps its per-category
  numbering, the app its colored dots. The per-section "Findings" block in the PDF uses the same "custom — quick" wording.
  `Finding` gained optional `custom` / `quick` (stored apart from now on, plus the combined `text`); findings saved
  before Oct 16 have neither and show their stored `text` unchanged (`Finding.lineParts` / `detail`). TODO(backend): sync both fields.
- **Flag a finding / Concern / photo flag** (`FindingSheet`, `AppStore.addFinding(custom:quick:…)`): picking a quick
  comment no longer overwrites the Description; the dropdown keeps its own value and starts with "No quick comment".
  The Description is required only when no quick comment is picked ("Describe the finding or pick a quick comment.").
  Concern findings: custom = "<item>: <description>", or "<item>" alone (so "**Section** — <item> — <quick>"). From a
  photo, the sheet is prefilled with the photo's quick and custom comments (a saved "quick — custom" photo comment is
  split back into the two fields; a description that repeats the quick comment is not stored twice).
- **Photo markup:** no "Comment" label; the quick-comment dropdown takes the full row ("Draw" / "Stamp" labels stay).
- **Report preview scroll bar** (`Views/Inspection/PDFScrubber.swift`, used by both the Generate-report preview and
  the generated-PDF preview): a draggable blue thumb on the right edge, below the top bar; only the thumb takes
  touches (normal scrolling everywhere else), a "Page X of N" bubble shows while dragging or scrolling and fades 1.2 s
  after, the thumb dims when idle. Follows pinch-zoom, rotation and iPad window resizes; VoiceOver: adjustable, one
  page per swipe.
- **Cover footer:** "This inspection report was prepared by <Company name>." (client Nov 17, 2026; was "is the property of") with the name underlined; the name is
  the signed-in company's Company profile name (`state.company.name` → `ReportData.companyName`, `{companyName}` in the
  JSON template — nothing hard-coded). Still wraps beside the theme art.
- DEBUG: `-sampleFindings` (the client's Oct 16 examples through `addFinding`, plus one pre-Oct 16 finding; prints
  FINDINGTEST lines), `-photoComment TEXT` (markup / flag prefill), `-companyName NAME` (rename the company),
  `-scrubTo F` (with `-openPreview`: scroll to fraction F and hold the dragged look).
- Screenshots: `screenshots/oct16-*.png` — 01 Summary screen vs PDF summary page, 02–05 markup / flag sheet, 06–08
  iPhone scroll bar (held, dragged, idle), 09–10 iPad Pro 13" portrait / landscape, 11–12 cover footer (demo company /
  renamed company).

## QA list Oct 14 + client round Oct 17 (shared data v1.8 / v1.9, built Oct 21)

**QA (team, Oct 14)**

1. **No auto-selection on focus.** The app's single-line field is now `CaretTextField`: a select-all UIKit issues while giving it
   focus (hardware-keyboard Tab, Return-chain / programmatic focus) becomes a caret at the end; a Select All the user picks later
   still works. The app-wide `TextSelection` guard (SwiftUI `TextField` / `TextEditor`, every UITextField / UITextView) now
   re-checks 0.12 s and 0.3 s after focus too, since UIKit can apply the selection after the begin-editing callback.
2. **Join a company → Company code** accepts the full code: typing the 3rd letter inserts the "-" (backspace removes it),
   letters uppercase, digits after the dash (max 4), paste "vis-4827" / "VIS4827" works → `VIS-4827`.
3. **Temperature (°F)**: optional leading "-" and one decimal point (one digit after it) — `72.5`, `-4.5`; −60 … 140.
4. **Make owner / Make admin**: the signed-in user's inspector row wasn't recognized (the demo company's rows were seeded with
   their own ids, so `isCompanyOwner` was false and Make owner never showed / did nothing). `AppStore.loadSession` now gives the
   user's row (matched by email) the user's id once and saves it; owner detection also falls back to the email. Make owner
   (after its confirmation) and Make admin write the team in one change and save immediately (`saveAppStateNow`); both survive
   a relaunch. Only admins can toggle admin / remove; nobody can change the owner's row or their own.
5. **Company profile is read-only for non-admins**: a note ("Only your company admin can edit…"), the logo, the details as text,
   the agreement card with View / Open only — no Upload logo, fields, Save or agreement edit. The store refuses logo /
   agreement / profile writes from non-admins too (TODO(backend): enforce on the server).
6. **Subscription remembers the card**: only a display reference is stored — `SubscriptionState.cardOnFile`
   (`CardOnFile`: brand, last 4, expiry month / year, `squareCardID` placeholder — TODO(backend): Square Cards API customer card
   id). The card number and CVC are never stored. On update: "Use this card — Visa •••• 4242 (exp 08/28)" (default) or "Use a
   different card" (shows the card form). An expired card isn't offered. Plan & billing → Payment shows the same line.
7. **Remove inspector asks first**: "Remove <name>?" — what they lose — Remove / Cancel.
8. **Uploaded agreement opens**: the agreement card had no link for an uploaded file. It now shows **Open** (everyone; Quick
   Look for PDF, Word and images) beside Use VIMS agreement (admins); upload also accepts images.
9. **Plan descriptions are multi-line**: each plan card has a wrapping description box (saved with Save), the add-plan form too
   (200 characters, line breaks kept); the Subscription screen wraps them.
10. (Android only.)
11. **Trial "days left" dialog** scrolls inside the screen when it doesn't fit (large text, small windows) so its buttons are
    never cut off; it stays centered when it fits.

**Client (Jeremy, Oct 17)**

1. **Photo source**: the Add tile opens a menu — **Photo Library**, **Camera**, **Files / Drive** (document picker: iCloud
   Drive, Google Drive and other providers; images only, read with a coordinated security-scoped read), with icons like
   Jeremy's reference. The picked image goes straight into markup as before. On iPad the menu hangs off the tile.
2+3. **Cover picker is one page**: preview, **Color**, **Theme** (category), **Picture** ("No picture" first, then the
   category's pictures with thumbnails) and **Style** (Shaded, Framed, Solid — the JSON order). Solid is a style and can carry
   a picture (drawn over the solid fill). A cover saved with the old "Solid" category decodes as style Solid + No picture
   (`CoverChoice` migration; the picker lists the first category's pictures). "No picture" is stored as an empty `option`.
4. **Summary → long-press → Remove finding** asks "Remove this finding?" (the finding line, Remove / Cancel).
5. **Cover footer box** (`covers.layout.footer.box`): the ownership notice sits in the same box on every cover — bottom-left
   (0.55–4.25 in, never past the center line), the right-hand box when the picture is on the left (4th of July); centered in
   the box, drawn above the art, company name underlined; a long company name steps the size down (to 9 pt) to stay inside.
6. **Address of Inspection, 2nd line**: its underline starts and ends exactly under the first line's value underline.
7. **Address split**: wizard step 1 is Inspection address (street, "Street address") → **City** (required) → State → **ZIP
   code** (optional; digits, "-" inserted after 5 → `84015` / `84015-1234`, validated) → the state's notes. City / ZIP code are
   inserted by the app until the shared JSON lists them (`WizardRules.step1`), stored in the inspection's `fields`
   ("City", "ZIP code"). Cover line 2 = "City, ST ZIP"; list subtitle "City, ST"; emails "street, City, ST ZIP".
   Existing inspections are split once at sign-in (`Inspection.splitLegacyAddress`: "1428 Ridgeline Dr, Ogden, UT 84403" →
   street / Ogden / UT / 84403, unit suffixes kept); text that doesn't read cleanly stays as it was and still shows.
8. **`visibleIf`** (generic, `ItemVisibility`): `{q, atLeast: n}` and `{q, includes: option}` on any item; hidden items are not
   shown, validated or printed (their answers are kept). Lead shows "Sample N location" for N ≤ Samples taken.
9. Meth Test photo category **Cartridge Result** (data) shows.
10. Meth Test **Other** + "Other area tested" (visibleIf includes Other).
11/14. **Section titles** (`title`): "Septic System", "Wood Destroying Organism Inspection" — wizard chips, Sections list,
    drawer, section / photo headers, Summary, report contents, PDF section bands / photo pages / Summary of Findings, Manage
    checklist. `name` stays the stored key (`ChecklistCatalog.title`).
12. **`reportNote`** (generic): Radon's two paragraphs print under the measured level, above Overall condition.
13. **Form reports** (data v1.9 `formReports`, `Report/FormReports.swift`): Wind Mitigation and Termite use the same form item
    list on every depth (no Overall condition). On first open, `prefill` items take the inspection / company values (owner
    name, street, city, ZIP, phone, email, license type "Home Inspector", inspector initials); never-opened forms print those
    values too.
    - **Wind Mitigation → OIR-B1-1802 (Rev. 01/12)**, 4 pages like the official form: header, Inspection Date, Owner
      Information grid, NOTE, Q1–Q7 with every official answer in full and ☐/☒ boxes (filled values underlined), the 2.1
      roof-covering table, the Opening Protection Level Chart with X marks (D shaded for glazed openings), A–X with .1–.3, the
      qualified-inspector block (license checkboxes, printed name; signature / date / homeowner lines blank) and the statutory
      text; every page footer "Inspectors Initials … Property Address …", the validity note and "OIR-B1-1802 (Rev. 01/12)
      Adopted by Rule 69O-170.0155 · Page X of 4" (second render pass knows the total).
    - **Termite → Wood Destroying Insect Inspection Report**: VIMS's own one-page layout (Sections I–V, ☐/☒ A/B with the 1–3
      descriptions, previous treatment, recommendations, obstructions table, comments / attachments, blank seller and buyer
      signature lines, one neutral line). Not a copy of NPMA-33 (copyrighted; no NPMA wording or marks).
    - Each form's photos print on a pictures page right after it.
- **Splash** (team Oct 14): `vims-splash.mp4` (720×1280) when the window is taller than wide, `vims-splash-wide.mp4` (1280×720)
  when wider (iPad landscape); chosen once at launch; 10 s, timeout = length + 3 s (`SPLASHTEST ended after 10.46 s, at 10.00 of 10.00 s`).
- DEBUG: `-oct17 fill|blank` (adds Radon, Meth Test, Termite, Lead, Septic, Wind Mitigation, marked done; `fill` answers them and
  gives the forms a photo, `blank` leaves the forms unopened). UI-test plans gained `longPressAt`.
- Screenshots `screenshots/oct21-*.png` (iPhone 17; `oct21-ipad-*` iPad Pro 13"): `a01`–`a11` QA items, `b01`–`b12` client
  items, `c1-wind-page1…4-vs-official` (our PDF beside the client's OIR-B1-1802), `c1-wdi-report-vs-npma33-reference`,
  `c1-*-pictures-page`, `c1-wind-page1-prefill-only`, `c2` wide splash.

## Team QA Oct 22 (shared data v1.9.1)

- **Auto-sync** (`AppStore.requestAutoSync`): with Settings → "Auto-sync when online" on, queued inspections sync by
  themselves — when the connection comes back, when the app comes to the foreground, when auto-sync is switched on /
  a session loads, and 3 s after a save or report (the delay restarts on every edit). Quiet (no toast); the header pill
  and "N inspections waiting" drop to Synced / "Everything is synced". An inspection edited during an upload stays
  queued and goes again. Off = **Sync now** only. TODO(backend): `SyncService` is still the local stub.
- **Numbers while typing** (`FieldKind.filter` + `FilteredTextField`): a character a numeric field can't take is simply
  not accepted. Temperature: digits, one ".", optional leading "-", 1 decimal, max 5 characters (−60–140 on Next as
  before). Total sq ft: whole numbers, number pad, grouping commas ("2,450"). Valuation: 2 decimals, grouping commas.
  Lot size: 2 decimals. Checklist `num` items: 2 decimals unless `decimals` (Radon "Measured level (pCi/L)": 1,
  0–999.9) or `integer: true` (counts, years, Septic "System number" 1–99 → number pad). Integer digits are capped at
  the max's length. **Whole-number fields**: a typed or pasted "." and everything after it is discarded (paste
  "2450.5" → "2450"; "2450" + "." + "5" stays "2450", never "24505"), with a brief "Whole numbers only" under the field.
- **Keyboard**: a tap anywhere outside the active field closes it, on every screen (`KeyboardDismiss`: one
  non-cancelling tap recognizer per window — scrolling, buttons and chips still work; a tapped button both acts and
  closes the keyboard).
- **Confirmations** are centered alerts with a short title and message and explicit buttons (iOS 26 turned
  `confirmationDialog` into a cramped popover without Cancel): inspection (above), plan ("Delete the “<plan>” plan?" /
  "It will no longer be offered on the Subscription screen." + "Your company will move to <next plan>." for the current
  plan), finding, inspector, checklist item / header, custom section, agreement block, revert to the VIMS agreement,
  discard agreement edits, Make owner, and a final "Delete your account?" after typing DELETE. (Photo × delete stays
  one tap, as in the prototype.)
- **Responsive**: the form badge row (Wind Mitigation "Uniform Mitigation Verification Inspection Form", WDI, Texas,
  4-Point) puts the hint beside the badge only when it gets ≥ 180 pt, else under it; the badge wraps on the narrowest
  phones (`BadgeHintLayout`). Header titles wrap to 3 lines (and shrink slightly) instead of truncating ("Wood
  Destroying Organism Inspection", Texas sections). Home rows on < 380 pt windows (SE / mini) put the status pill under
  the address; titles take 2 lines. Inspector emails shrink to fit. Audited on iPhone SE (3rd gen), iPhone 17,
  17 Pro Max and iPad Pro 13".
- **Data v1.9.1**: `wizard.defaults.inspType/loan` and the chip defaults are null (decoded as optional) — nothing is
  preselected on New Inspection except Checklist depth (from Settings), date/time (now), counts and Property type.
  **Type of inspection is required**: red "*", "Select the type of inspection" under the chips, scrolls there (TX
  still auto-selects Texas). Demo seed inspections keep sample chip answers (`DemoSeed.sampleChoices`).
  Meth Test (High Detail) "Test date" / "Test time" are date / time pickers; an old "Test date and time" text (+ AM/PM
  chips) moves onto them when the section opens and in the report (`SectionAnswers.migratingSplitDateTime`), else the
  old text is kept as the date answer.
- DEBUG: `-offlineFor N` (offline for N s, then reconnects), `-markQueued`, `-autoSync on|off`, `-methLegacy [TEXT]`
  (with `-oct17`), `-confirmAlert` (Delete account: type DELETE → the final alert).
- Screenshots `screenshots/oct22-<device>-*.png` (`iphoneSE`, `iphone17`, `iphone17ProMax`, `ipad13`).

## Client round Oct 22 (shared data v1.9.2)

- **vimsinspect.com addresses**: defaults `support.feedbackEmail` = support@vimsinspect.com, `support.reportBcc.email` =
  quality@vimsinspect.com, `support.platformOwners` = masteradmin@ + admin@vimsinspect.com (both get "VIMS owner").
  `support.replacedDefaults` / `domainEmails` decode as optional. On launch `PlatformSettings.migrateReplacedDefaults`
  replaces a stored Feedback or BCC address that still equals an old shipped default (trimmed, case-insensitive) with
  the current default; an address the owner typed is kept. Help & feedback, Settings → Send feedback and How VIMS works
  use `AppStore.supportEmail` (blank → the JSON default). No old address is hard-coded.
- **Phase 2 — Plumbing** (Pre-Drywall 4-way) gains "Shower pan filled for testing" and "Shower pan leaking" (Yes / No)
  before Comments, from the JSON; saved Phase 2 inspections open unchanged (answers are keyed by question).
- **Covers**: Holidays gains Halloween (the Fall art and rect); Seasonal is unchanged.
- DEBUG: `-seedPlatform "FB|BCC"` (store those addresses as an older build would; the migration runs on the next
  launch), `-platformStatus` (PLATFORMTEST lines), `-section NAME` with `-screen phase1|phase2` (e.g. `Plumbing`).
  Screenshots `screenshots/oct22b-*.png` (`oct22b-pdf-*` are pages of the generated PDF).

## Client round Oct 23–25 (shared data v1.10.0)

- **Covers**: new Spring, Christmas and Fall art, `halloween.webp` for Halloween and Holidays → **Cinco de Mayo**
  (`cinco-de-mayo.webp`). `SharedCovers` is a synchronized group, so new files are bundled automatically (checked in the
  built .app). The art is drawn at its JSON rect, which now matches each image's aspect ratio and stays right of center,
  clear of the footer box. Picker thumbnails and the PDF cover verified (`oct25-13-pdf-covers-*`, `oct25-ipad-04-*`).
- **Type of inspection**: `wizard.retiredInspectionTypes` ("Code") is not offered for new inspections; an inspection saved
  with it keeps the chip while edited and still opens, lists and prints its type. Tapping the selected chip again
  deselects it; Next then shows "Select the type of inspection" (still required).
- **Areas locked** (`wizard.areasLockedTypes`: Phase 1, Phase 2, Tests Only, 4 Point): step 3 shows one note ("Not used for
  a Tests Only inspection" / "Not used for a 4 Point Inspection") and the exterior, interior room and utility chips
  disabled (dimmed, not tappable, VoiceOver "dimmed" + the note as hint); Bedrooms / Bathrooms / Hallways stay editable.
  The choices are kept, so another type unlocks them as they were. The builder ignores them for these types.
- **Builder**: phase layouts use the same entry forms as `standardLayout` (`link`, `sections`, `always`, `optional`,
  `order`, `sub`). **Tests Only** = Inspection Info + Testing (the tests chosen in step 4, plus admin custom Testing
  sections) + Summary.
- **No sync in Phase 1** (`features.sync`, decoded as optional, false when absent): no header sync pill, no Settings →
  Sync section, no "Waiting to sync" tile (Home shows "In progress"), no "Queued" status (a generated report is Done ·
  "Report ready"), no offline/sync banner or wording (Report ready, sign-out alert "Your inspections stay saved on this
  device.", How VIMS works, Delete account). `requestAutoSync` / `syncNow` / `performSync` return immediately. Turning
  the flag on restores the Oct 22 behavior unchanged.
- **How VIMS works**: "Everything saves on your device … not copied to a server"; the support link is
  `AppStore.supportEmail` (support@vimsinspect.com, also after upgrading from a build that stored VIMSInspect@Gmail.com).
- **Admin-edited sections** now remember the JSON items they were saved against (`SectionDef.baseItems`), so items the
  JSON adds later (e.g. Phase 2 Plumbing's shower pan items) still show in an edited section. Edits saved before this
  build have no record and are used as saved (re-save the section in Manage checklist to pick new items up).
- **Free trial**: with the trial over and no active subscription, every New inspection (Home +, Home button, side menu,
  and the wizard route itself) shows "Your free trial has ended" (Not now / Subscribe); the wizard refuses to build a new
  checklist. Existing inspections still open, edit and share / re-send their reports. Home: "Free trial ended ·
  Subscribe"; the sign-in splash, Plan & billing and Subscription say so too.
- **One free trial per device** (`Data/Store/DeviceTrial.swift`): the first Create account on a device records its
  trial start in the Keychain (`AfterFirstUnlockThisDeviceOnly`, survives reinstalling the app). A later company created
  on the same device starts with the trial used ("This device has already used its 30-day free trial.",
  `SubscriptionState.deviceTrialUsed`). Builds before this backfill the record once from the companies on the device.
  The demo account's trial clock is kept there too, so reinstalling or re-seeding never restarts it (Release has no
  launch-argument paths at all). TODO(backend): the server enforces this with Apple DeviceCheck.
- **Inspection agreement** v2026-10-25 (Wind Mitigation Inspection service line, agent name / email on separate lines)
  shows in the viewer, editor and PDF straight from the JSON; a company's edited or uploaded agreement is kept (the
  locked form block always comes from the current VIMS agreement).
- DEBUG: `-resetDeviceTrial` (clear the Keychain trial records), `-deviceTrialStatus` (DEVICETRIAL lines), `-wizType TYPE`
  (wizard draft type), `-depth` now also applies to `-screen phase1|phase2`, `-showerPan` (with `-screen phase2`: answer
  and finish Plumbing's shower pan items), `-staleOverride NAME [-legacyOverride]` (CHECKLISTTEST), `-inspection Code`
  (a retired-type inspection). `-resetData` also restarts the demo's trial clock.
- Screenshots `screenshots/oct25-*.png` (iPhone 17, upgraded from 8bcc54f: 01–18; `oct25-ipad-*` iPad Pro 13", fresh).

## Client Oct 28 (shared v1.11.0)

- **Master admin** (`support.platformOwners`: masteradmin@ + admin@vimsinspect.com, trimmed, case-insensitive; another
  domain such as vimsinspection.com is not an owner). Owners get a "Master admin" badge on the Settings account card and
  the side-menu header, and a clearly labeled **Master admin** section in both the side menu and Settings (right under
  the account): Plans & pricing, Report quality copy (BCC), Feedback & support. **Plans & pricing is master admin only**:
  removed from the company Admin group, and the route shows "Not available" for anyone else (like the BCC / feedback
  screens). Company admins keep Manage checklist and Inspectors; a master admin who joined a company as an inspector
  sees the Master admin section without the company Admin group.
  *What was wrong on iOS:* the owner flag itself was already set correctly — checked on the 31068ba build with
  " Masteradmin@VIMSInspect.com " through Create account and at session restore (`isPlatformOwner=true`). The owner
  screens were the problem: two rows labeled "VIMS owner" at the very bottom of Settings (below the fold), nothing in the
  side menu, no badge, while Plans & pricing showed for every company admin — so a master admin looked exactly like any
  company admin (`screenshots/oct28-00-before-31068ba-owner-settings.png`). Also `-signInAs` now trims its email.
- **VIMS plans & prices are VIMS-wide** (`PlatformSettings.plans / extraInspectorMonthly / extraInspectorYearly`, stored
  once in SwiftData; nil = the shared JSON). Older builds kept a per-company copy that company admins could edit;
  `AppStore.applyPlatformPricing()` now mirrors the VIMS plans into the signed-in company on every session load, so
  upgraded companies get the Oct 28 prices; a company whose plan was deleted, or that is on a "Coming soon" plan without
  an active subscription, moves to the first plan it can pick. TODO(backend): server-owned (Square catalog).
- **Pricing (data v1.11)**: App only $34.95/mo or $385/yr; additional inspector $24.95/mo or $275/yr; Pay per report $5
  (no yearly); Portal + App $74.95/mo or $825/yr, `comingSoon` → "Coming soon" pill, dashed dimmed card, not selectable.
  New keys decode as optionals (`PlanDef.priceYearly / comingSoon`, `SubscriptionDef.extraInspectorYearly /
  billingPeriods`, `SubscriptionState.billingPeriod / extraInspectorYearly`). **Subscribe**: Monthly / Yearly segmented
  choice (disabled with "… has no yearly option." for Pay per report); each plan shows the chosen period's price with the
  other underneath; the plan and period are a draft saved by Start / Update subscription; extra inspectors, the total
  ("Monthly total" / "Yearly total") and "auto-renews monthly / yearly" follow the period; the confirmation says "billed
  yearly · $660.00/yr". **Plan & billing**: Plan "App only · $385.00/yr", Billing period, Inspectors "1 × $275.00/yr",
  Yearly total, next billing +1 year. Settings → Plan & billing subtitle "App only · Yearly · $660.00/yr". **Plans &
  pricing** (master admin): Monthly and Yearly price per plan (Yearly blank = monthly only), per-report price for Pay per
  report, Additional inspector monthly + yearly rates, add a plan with an optional yearly price. Billing is still the
  local stub (TODO(backend) Square).
- **Restore checklist to original** (Manage checklist, company admins): a summary card ("2 edited sections and 1 custom
  section you added.") with **Restore entire checklist to original**; each edited VIMS section has an amber **Edited** pill,
  a "Your company changed this section. · Restore original" row under it, and the group header counts "N changed"; Edit
  section shows "Edit section · Edited" and a Restore original button. Every restore asks first (centered alert explaining
  that it removes the company's changes and that inspections already started keep their saved checklist). Restoring
  removes the overrides / custom sections, so new inspections get the JSON defaults. **Inspections already created keep
  their checklist**: before the overrides are removed, every inspection of the company on the device that uses one of those
  sections (the user's and teammates' who signed in here) stores the definitions in `Inspection.savedSections`;
  `AppStore.catalog(for:)` lets them win for that inspection (entry, photos, summary, report), and re-editing it in the wizard
  keeps its restored custom sections. Manage checklist / Edit section routes are admin-only.
- **Master admins need no trial or subscription** (`AppStore.isSubscriptionExempt`; TODO(backend): the server grants
  this with the owner role): no trial splash, no "Your free trial has ended" / "This device has already used its 30-day
  free trial" / Subscribe prompts, New inspection always works (also with the company's trial over); Home shows "Master
  admin · no subscription needed" instead of the trial banner, Settings → Plan & billing and Plan & billing / Subscribe say
  the same instead of a countdown or plan. A master admin's Create account doesn't use up the device's free trial
  (`Bootstrap.newCompany` skips `DeviceTrial` for owners; the one-time backfill ignores companies owned by a master admin),
  so a real company created on that device later still gets its 30 days. Non-owners are unchanged.
  Screenshots `screenshots/oct28b-*.png`; `-deviceTrialStatus` now prints `exempt=`.
- DEBUG: `-ownerStatus` (OWNERTEST), `-pricingStatus` (PRICINGTEST), `-checklistStatus` (CHECKLISTTEST), `-customSection
  "NAME|Group"`, `-confirmRestore NAME|all` (with `-screen manage`), `-period monthly|yearly` / `-plan ID` (with `-screen
  subscribe`).
- Verified on iPhone 17 (iOS 26.5), upgraded in place from a 31068ba build with an edited checklist (Roof, Chimney), a
  custom section, an active monthly subscription and a saved master-admin session, then on a fresh install: Create account
  typed as " Masteradmin@VIMSInspect.com " (badge + Master admin section), sign-in with " MasterAdmin@VIMSInspect.COM ",
  Join with " Admin@VIMSInspect.com " (owner, not company admin), session restore, masteradmin@vimsinspection.com (not
  an owner), a non-owner company admin (no Plans & pricing; route blocked), a master-admin price edit showing up for another
  company, both restores and their effect on existing inspections, Subscribe Monthly / Yearly with 2 inspectors → $660.00/yr.
  Screenshots `screenshots/oct28-*.png`.

### iOS 0.23.0 (24) — client Oct 28, 2nd round (shared v1.11.1, EULA 2026-10-28)

- **Version**: `MARKETING_VERSION` 0.23.0, `CURRENT_PROJECT_VERSION` 24 in every configuration (was 0.1.0 / 1). Bundle
  identifier unchanged (`com.vims.app`).
- **Restore block at the top of Manage checklist** (under the intro hint, above Add section; company admins and master
  admins alike): "Restore checklists" card with **Restore all checklists** (the existing whole-checklist restore and
  confirm, retitled "Restore all checklists to the original?") and **Restore selected checklists** (each section is one
  checklist). Both are disabled with "Your checklist matches the VIMS original, so there is nothing to restore." when
  nothing is edited. The picker sheet (`RestorePickerSheet`) lists only Edited / Added sections with those tags (custom
  sections are now tagged **Added** in the list too), a checkmark toggle per row (52 pt rows) and Select all; "Restore N
  selected" opens one confirm naming the sections ("Restore 2 checklists?" — "“Roof” goes back to the VIMS original.
  “Solar Panels” was added by your company and is removed. …"). `AppStore.restoreSections(_:)` reuses the per-section
  restore (started inspections keep their checklist via `savedSections`; added sections are removed) and shows one toast.
  The per-section Restore original stays.
- **Plans & pricing**: the Additional inspector card says "Applies to every plan, so it can’t be deleted." (no Delete).
- **EULA 2026-10-28** (Revised October 28, 2026): bundled from shared/legal/eula.json through the SharedLegal group; the
  version change shows the "Updated license agreement" gate once to every signed-in user, then not again. 3.5 and the
  section 13 "Notices to Us:" address paragraph render as ordinary paragraphs.
- **Cancellation per EULA 4.1 / 12.3 / 12.4**: monthly — unchanged, active until the next billing date, then stops
  renewing (no refund). Yearly — the confirm says access ends today and shows the pro-rated refund (price paid × days
  remaining ÷ days in the period, rounded to cents, e.g. $660.00 × 200 ÷ 365 = $361.64) that "will be refunded to your
  card"; Yes, cancel sets `active = false` with `SubscriptionState.endedAt / refundAmount / refundDays` (optional, older
  data decodes), and Plan & billing shows "Cancelled · ended <date>", Access ended, Pro-rated refund and an explanatory
  card. New inspections are then gated like an ended trial ("Your subscription has ended" / Home "Subscription ended");
  master admins stay exempt. `paidAmount` is recorded on Start / Update subscription (nil on older data → current total).
  Billing periods now roll forward from `startedAt` (`billingPeriodBounds`), so "Next billing" is never in the past.
  TODO(backend): Square cancel + Square refund (`SubscriptionService.cancelSubscription(period:refund:)`).
- DEBUG: `-pickRestore [-pickAll]`, `-confirmRestore picked|"A,B"`, `-subPeriod monthly|yearly` and
  `-subStartedDaysAgo N` (with `-activeSub`, prints CANCELTEST), `-confirmCancel` (with `-screen billing`).
- Verified on iPhone 17 (iOS 26.5) with real taps through the VIMSUITests plan runner. Screenshots
  `screenshots/oct28c-*.png`.

### iOS 0.24.0 (25) — client Oct 29 (shared v1.12.0)

- **Version**: `MARKETING_VERSION` 0.24.0, `CURRENT_PROJECT_VERSION` 25 in every configuration. Bundle identifier
  unchanged (`com.vims.app`).
- **Checklist data v1.12.0** (bundled straight from shared/data through the SharedData group): Exterior Walls (High
  Detail) "Water Pressure rating" Good / Low / High; Outside Utilities "Compressor size (home sq ft)"; Garage + Attic
  "Receptacles" gain "Non GFCI"; Garage, Attic and Kitchen gain "GFCI receptacles (count)" and "Standard receptacles
  (count)" (whole numbers). They reach existing inspections the way new items always do (inspections read the live
  checklist; a company edit saved with `baseItems` gets the new JSON items merged in) and print in the report.
- **`renamedFrom`**: answers are keyed by header path + question, so `SectionAnswers.migratingRenamed` (part of
  `migratingLegacy`, used by the section screen and the report) moves an answer saved under "…›Compressor size (sq ft)"
  onto the renamed item when the new key is empty. A company edit (or an inspection's kept `savedSections`) that still
  has the old label is renamed in `ChecklistCatalog.syncingJSONChanges`, keeping the admin's other changes; the new
  label counts as known, so it isn't added twice and stays deleted if the admin had deleted it.
- **`optionsFromCount` / `defaultFromRoomNumber`** (Bathroom No. / Bedroom No., High Detail): `ChecklistCatalog` carries
  the inspection's room counts (`catalog(for:)`, report), and `items(_:depth:)` lists "1"…n (minimum 1; static options
  when the count key is missing). Changing the count in Inspection info changes the options at once. A saved answer
  outside the range stays shown as a chip. On a numbered room section's first open (`AppStore.prefilled`) the item is
  pre-answered with the room's number ("Bathroom 2" → "2"), still changeable; sections opened before keep their answers.
- **Progress**: sections only become Done on Save, so the pre-answer can never complete one. It also doesn't make a
  section (or the inspection on Home) "In progress": `hasEnteredContent` ignores answers equal to the room-number
  pre-answer, the same way the preselected Overall condition never counted. Any other answer, comment or photo does.
- **Photo zoom**: the camera is `UIImagePickerController` (system pinch zoom, unchanged). The markup viewer now zooms:
  two-finger pinch (1–5×, about the fingers) and two-finger pan, double-tap 2.5× / reset, "Reset zoom" pill; one finger
  still draws and stamps (`MarkupTouchSurface` — a second finger cancels the stroke in progress). Marks scale with the
  photo and are saved at the same place and width as before.
- **Icons**: "save-return-svg" is now a plain right arrow in shared/icons/icons.json (read at runtime, no app change);
  the Pictures page "Save & continue to summary/report" uses it too (was the check icon).
- DEBUG: `-roomCounts "bathrooms=2,bedrooms=3"`, `-addRooms "Garage,Attic,Kitchen"`, `-legacyCompressor V`,
  `-oct29Fill`, `-oct29Status` (OCT29TEST lines), `-oldCompressorEdit`, `-scrollToItem Q`, `-markupZoom Z`.
- Verified on iPhone 17 Pro (iOS 26.5). Screenshots `screenshots/oct29-*.png`.

### iOS 0.25.0 (26) — client Oct 30 (shared v1.13.0)

- **Version**: `MARKETING_VERSION` 0.25.0, `CURRENT_PROJECT_VERSION` 26 in every configuration. Bundle identifier
  unchanged (`com.vims.app`).
- **One combined Receptacles item** (data v1.13 `countChoice`, 28 items in 25 High Detail sections; the separate "GFCI"
  Yes/No, the old single-choice Receptacles and the Oct 29 count fields are gone from the shared data): `ItemKind
  .countChoice` with `countOptions`, `exclusive`, `countPlaceholder`, `replaces` on `ItemDef`. `CountChoiceInput`
  (Views/Inspection/SectionEntryView.swift): None on the first row, then GFCI and Standard each on a row with the button
  on the left and a "# of receptacles" field on the right (number pad, whole numbers 0 – 999, optional, VoiceOver
  "Number of GFCI receptacles"). None clears every other choice and count; GFCI and Standard toggle and combine;
  typing a count above 0 selects its option (any count clears None); deselecting clears the count.
- **Answer encoding** (`CountChoice`, Data/Models.swift): like an `airReading` — `SectionAnswers.choices[key]` = the
  selected options (so answered / In progress, `visibleIf {includes}` and the report work like any choice item) and
  `text[key]` = the counts as a compact JSON object (`{"GFCI":4,"Standard":6}`). No new stored fields. Answered = at
  least one option selected.
- **Report**: prints "GFCI (4), Standard (6)", "GFCI" (selected, no count) or "None" (also on form pages if ever used).
- **`replaces`**: a company checklist edit that still has the old items gets them swapped for the combined item in the
  place of the first one, under the same sub-header, old items found by label and type (not label alone — many old
  single-choice items are also called "Receptacles") — `ChecklistCatalog.swappingReplaced`, applied when the company
  copy is read, so Manage checklist shows and saves the new item. `ChecklistCatalog.adding` (how a company edit /
  saved checklist gains new JSON items) never adds a combined item to a list that still has any label it replaces.
- **Started inspections keep their checklist**: iOS inspections read the live checklist, so each inspection created
  before 0.25.0 (`Inspection.checklistVersion == nil`) is migrated once at sign-in (the user's and teammates' on the
  device): every section it uses that v1.13 changed is stored in `Inspection.savedSections` as it was started —
  the company's edit as stored, or the shared section with each combined item put back to its v1.12 items
  (`LegacyReceptacles.swift`, generated from v1.12; substituting all 28 gives back the v1.12 lists exactly). Saved
  sections are never swapped (`ChecklistCatalog.savedNames`, also in the report), so old answers stay shown and printed
  and no duplicate item appears. New inspections (and the demo seed) get `checklistVersion` = data version and the
  combined item.
- **Manage checklist**: the combined item can be renamed, moved and deleted like any item; its type and buttons are
  read-only ("Buttons + counts", "These buttons are fixed."). Restore original works as before.
- **Report quality copy** (client Oct 30): removed from the device mail compose (no Bcc); setting kept (On/Off + address)
  with new intro / subtitle text; TODO(backend) server send. `-mailSelfTest` prints `bcc=[]` and `qualityCopy=`.
- DEBUG: `-oct30New`, `-oct30Fill`, `-oldReceptacleEdit NAME`, `-oct30Status` (OCT30TEST lines), `-createOwnerAccount`.
- Verified on iPhone 17 (iOS 26.5): a 0.24.0 (25) build with an in-progress High Detail inspection (Landscaping
  Receptacles GFCI + GFCI Yes, Bathroom 1 GFCI No, Kitchen counts 5 / 4 + Receptacles GFCI Yes, Garage Non GFCI + 2 / 6)
  upgraded in place: every old item and answer intact, no duplicate keys, report lines unchanged; a new inspection shows
  the combined item. Screenshots `screenshots/oct30-*.png`.

### iOS 0.26.0 (27) — client Oct 30, 2nd round (shared v1.14.0)

- **Version**: `MARKETING_VERSION` 0.26.0, `CURRENT_PROJECT_VERSION` 27 in every configuration. Bundle identifier
  unchanged (`com.vims.app`).
- **Planned Maintenance Recommendations** (data v1.14 `notes: true`, `_notesSectionAbout`): `SectionDef.notes` /
  `isNotes`, `ItemDef.maxLength`. `ChecklistCatalog.items` ignores the depth for notes sections (High Detail, Standard
  and Fast all show the same 10 lines), `photoCategories` is empty, `defaultAnswers` has no Overall condition.
  `SectionEntryView.notesContent`: one `NotesLineCard` per line (label, the JSON placeholder, a text field that grows to
  show the whole entry, capped at the item's `maxLength` 300 while typing, a count from 260 characters, Return closes
  the keyboard). No Overall condition, photo buttons, Concerns / Flag a finding or Comments box (only the lines print).
  Nothing is validated: Save / Save & next work when every line is blank. Answers are `SectionAnswers.text[key]` like
  any text item (no new stored fields).
- **Progress**: `AppStore.progressSections` leaves out a notes section with nothing written (`isBlankNotes`), so it
  never blocks 100% and counts only once something is written; its pill reads "Optional" (group count "Optional"
  instead of 0/0) until it is Done or written in.
- **Layout**: the new standardLayout heading "Planned Maintenance" sits right before Summary (only the standard
  layout; Phase 1/2, Texas, 4 Point and Tests Only have their own). New inspections get it from `buildGroups`.
  Existing not-yet-reported standard inspections get it on sign-in (`AppStore.addingNotesHeadings`, via
  `upgradeStarted` with the v1.13 `keepStartedChecklist`, the user's and teammates' inspections on the device): the
  heading is inserted before the next layout heading present (Summary) and the section starts Not started. Groups,
  statuses, answers, photos, findings, `savedSections` and `checklistVersion` are otherwise untouched; reported
  inspections are skipped.
- **Report**: `ReportData.notesLists` — after the last checklist section's pages (and their photo pages), right before
  the Summary of Findings: "Planned Maintenance Recommendations" with only the filled lines as a numbered list
  (renumbered 1, 2, 3 …, whole entry wrapped). Printed when any line is filled (whatever the section status), left out
  when every line is blank. Generate report → Report contents lists it the same way.
- **Section numbers 99+** (no checklist number: Planned Maintenance, Phase 2 sections, added sections) show "—"
  instead of "99" in the PDF section bands and Report contents (`ChecklistCatalog.numberLabel`), like Android and the
  prototype.
- **Manage checklist**: the "Planned Maintenance" group (file icon) lists the section like any other. Edit section
  shows each line as "Text line · optional · up to 300 characters" (type fixed), "Add line" adds "Recommendation 11"
  (next free number, 300 characters); rename / move / delete, Save, the Edited pill and Restore original work as for
  any section (started inspections keep their saved checklist on restore, as before).
- DEBUG: `-oct30bFill` (lines 1, 2 and 5; `-oct30bLong` adds a 300-character line 7), `-oct30bStatus` (OCT30BTEST
  lines), `-openGroup HEADING` (Sections screen with only that group open).
- Verified on iPhone 17 Pro Max (iOS 26.5): a 0.25.0 (26) build seeded with an in-progress High Detail inspection
  (receptacle answers, 10 photos, 6 findings, a kept Kitchen checklist from a company edit + restore), a finished but
  not-reported one (all 34 sections Done) and two reported ones, then 0.26.0 installed over it. Stored records compared
  before / after: the two unreported ones changed only by the added heading and its Not started status; answers,
  photos, findings, savedSections, checklistVersion and report identical; the reported ones unchanged; the finished one
  stays 100%; OCT30TEST receptacle lines identical. Screenshots `screenshots/oct30b-*.png`.

### iOS 0.27.0 (28) — client Oct 30, 3rd round (shared v1.15.0)

- **Version**: `MARKETING_VERSION` 0.27.0, `CURRENT_PROJECT_VERSION` 28 in every configuration. Bundle identifier
  unchanged (`com.vims.app`). No stored fields added (nothing to migrate).
- **Inspection agreement filled in** (data v1.15 `agreementPrefill`, client: "the customer information does not pre-fill
  into the inspection agreement"): `Data/Legal/AgreementFill.swift`. `AgreementPrefillDef` reads the JSON leniently (labels,
  part, occurrence, the checkbox mappings, the button label); `AgreementFill.make(inspection, spec:, wizard:,
  inspectorName:)` builds the values (client name / phone / email, the signed-in inspector's full name, License/Reg #,
  state code, "Nov 3, 2026 9:00 AM", "<street>, <city>, <state> <zip>", # Units = the unit-mix total for Multi-Unit / 2 for
  Duplex, Total Sqft, agent name / email, printed client name) and the boxes to tick; `apply(to: AgreementContent)` fills
  them in — all pure functions. Header labels fill the n-th form line containing the label, closing labels the text block
  that has them (so a company's edited agreement is filled wherever its labels still match; a missing label is skipped);
  the first run of underscores after the label becomes the value with one space after the label; empty values keep the
  blanks. Text already filled in is never searched again. Boxes: ☐ → ☒ right after / right before the mapped text
  (property type — Duplex ticks Multi-Unit, Mobile / Manufactured nothing; inspection type — Component ticks its
  components, Texas / Tests Only / retired types nothing; tests; utilities — not for `areasLockedTypes`, whose utility
  choices are kept but unused; "NO Report to Real Estate Agent." when send-to-agent is off).
- **Bold values, ☒ that renders**: filled values carry private-use markers (U+E000 / U+E001) that the viewer
  (`InspectionAgreementView.rich`, AttributedString) and `AgreementPDF` draw bold in ink (IBM Plex Sans Bold; Plex Mono
  SemiBold, its heaviest weight, in the form block). IBM Plex has neither ☐ nor ☒, so both are drawn with one font that
  has both glyphs (`BoxGlyphFont`: the system fallback for ☐ when it also has ☒ — Menlo for the mono block, Apple Symbols
  for body text), 1.3× the text size so a tick is easy to see; the PDF form block keeps a fixed line height.
- **Entry points**: route `.agreement(state:fill:)` (`fill` nil = blank, as from Settings / Company profile, which stay
  blank with no button). Wizard step 4 "View Pre-filled Inspection Agreement" (step 1's View until 0.31.0) passes `store.agreementFill(draft)` — every step's
  current values, nothing saved. New **Inspection agreement** row on the inspection screen (`SectionsOverviewView
  .agreementRow`, file icon, "Filled in for <client> · Email to client" / "Filled in · Email to client"), right under the
  progress card above "Checklist · tap a group" (iPad landscape: under the progress card in the right column), for every
  inspection type and after the report.
- **Email inspection agreement**: full-width primary button after the last closing line, only with a fill. Builds the
  filled PDF `Inspection-Agreement-<Client-Name>.pdf` (company name when no client; Download in the header gives the same
  filled PDF) and opens the mail composer (`ReportMailDraft.agreement`): To = client email (empty when none), no CC / BCC,
  subject "Inspection Agreement – <street>" ("Inspection Agreement" without one), body per spec (Hi <first> / Hello,
  at <address> / on <date and time> left out when empty, "Also attached: <titles>, which <State> requires with the
  agreement." when the state has `stateRules` docs, inspector name, company, phone). Attachments: the PDF plus the state's
  documents (`ReportMailDraft.extraAttachments`, MIME type from the file extension). No mail account → share sheet with
  the same files, anchored to the button. Company's own uploaded agreement: the note "Your own agreement is attached as
  uploaded. It can't be filled in automatically." above the button and the uploaded file attached unchanged under its
  uploaded name (the VIMS text shown for reference stays blank). Nothing is stored, no toast on send.
- DEBUG: `-oct30cAgreement` (creates once / reuses the Oct 30 sample inspection: Dana Whitfield, 2550 NW Raleigh St,
  Portland, OR 97210, agent Kim Lopez, send to agent off, OR CCB 201544, Nov 3 2026 9:00, Component Roof + HVAC,
  Multi-Unit 8 units, 6400 sq ft, Radon + Wind Mitigation, Boiler; `-oct30cBlank` the same without client name / email /
  address / date), `-screen inspectionAgreement` (its agreement as the row opens it; `-agreementScroll email`,
  `-emailAgreement` taps the button), `-oct30cWizard` (with `-screen wizard`: the new-inspection draft gets those values on
  every step), `-oct30cStatus` (OCT30CTEST lines: filled lines, ticks, blank fill unchanged, edited-agreement fill, box
  fonts, PDF pages, mail draft), `-agreementDump` (each agreement email also writes draft.txt + attachments to
  Documents/agreement-dump/).
- Verified on iPad Air 11-inch (M4) (iOS 26.5): wizard → View filled (a typed client-name change shows), send-to-agent
  toggled on → the NO box unticked, inspection-screen row → filled agreement, Email → share sheet with the PDF + Oregon
  notice (simulator has no Mail account; draft dumped: To / subject / body as specified), own uploaded agreement attached
  byte-identical with the note, blank inspection ("Hello,", To empty, subject "Inspection Agreement", blanks kept),
  Settings → Company profile agreement blank with no button; the generated PDF rendered and checked (bold values, ☒ drawn).
  Screenshots `screenshots/oct30c-*.png`, PDF + page renders `screenshots/pdf/oct30c-*`.

### iOS 0.28.0 (29) — team QA Nov 2 (shared v1.16.0)

- **Version**: `MARKETING_VERSION` 0.28.0, `CURRENT_PROJECT_VERSION` 29 in every configuration. No stored fields added.
- **Septic System (High Detail)**: "Date of last pumping" and "Date of last filter change" are `date` items
  (`OptionalDateField`), "Depth of sludge (inches)" a `num` item on the decimal keypad with the placeholder "inches"
  (`renamedFrom` moves old answers).
- **`typeChangedFrom`** (new optional item key, `ItemDef`): `ChecklistCatalog.syncingJSONChanges` switches a saved copy (company
  edit or kept checklist, matched by label after the rename step) still of the old type to the JSON type and placeholder.
  It also stores the key on that copy; a copy holding the key is never switched again, so an admin who later picks another
  type in Manage checklist keeps it (a type choice made before the change, such as Pick one, is also kept).
- **Old answers**: an old typed date stays as typed in the field and the PDF until a date is picked (one that can be read,
  "03/15/2025", shows and prints as a date). Opening the picker no longer replaces it with today; closing it without picking
  keeps it. To choose today's date for such an answer, tap × first or pick another day and then today. An old non-numeric depth
  ("Okay") moves to the new label, shows in the field with no error on open, prints as typed, and on **Save / Save & next**
  shows "Enter a number (0 or more)", scrolls to the field and **blocks the save** until it is corrected or cleared. Answers
  still autosave, leaving by Back works, and a section already Done stays Done. The first accepted digit replaces the old text
  (`FilteredTextField`; before this every digit was refused); a letter is still refused; one backspace clears it.
- **Cleared answers stay cleared**: `migratingRenamed` always drops the old-label key, also when the new key already has a
  value, so nothing can be copied back onto a blank field on a later load. Focusing the field runs no filter; "Okay" stays.
- **Date popover**: a field in the lower half of the window opens its calendar above the field. Forced below, it was
  squeezed to two rows on iPhone.
- **Truncated chips** ("Y…", "N…", "Currently Vaca…", tester's "iPhone Duo"): `FlowLayout` measures and places through one pass
  (`arrange`). A subview whose ideal width fits the line is placed with `.unspecified`; only one wider than the line gets the
  line width, and `ChipView`'s text wraps with vertical `fixedSize`. Device not available here. Reproduced with
  `-chipScale`: at non-integer scales (2.61, 2.625, 2.75, 3.25) the old layout truncated chips depending on their position,
  at 1.5, 2, 2.5 and 3 it did not. Proposing a wider width (+0.01 pt, +1 pixel) or no height did not help; only no width
  proposal did. Selecting a chip made no difference here.
- **iPhone is still portrait only** in Release (`UISupportedInterfaceOrientations_iPhone`). DEBUG `-allowLandscape` lets a
  debug build rotate for layout checks.
- DEBUG: `-chipScale S`, `-allowLandscape`, `-nov2Old` (old Septic answers under the old labels), `-oldSepticEdit`, `-nov2Status`
  (NOV2TEST lines).
- Verified: iPhone 17 Pro portrait and landscape (`-allowLandscape`), real scale and 2.61 / 2.75 / 3.25, on-screen text read
  with Vision OCR before and after; iPad Air 11-inch (M4) upgraded in place 0.27.0 (28) -> 0.28.0 with answers and a company
  edit made in 0.27.0 through the UI. Not tested: the tester's device, and iPhone SE 3 (its simulator did not finish
  starting here); long labels were checked for wrapping on iPhone 17 Pro. Screenshots `screenshots/nov2-*.png`.

### iOS 0.29.0 (30) — app-only cleanup (shared v1.17.0)

Phase 1 has no network code, so nothing may claim a server does something.

- **Demo account off in Release**: see "Demo seed". `DeviceTrial` needed no change: `demoTrialStart` is only read when the
  demo is seeded, and `backfill` still recognizes an existing demo company by its join code.
- **Reset password** (`features.passwordReset` = "device", `ForgotPasswordView`): intro, Email ("No account for that email on
  this device." inline), `LAContext` `.deviceOwnerAuthentication` (`DeviceOwnerCheck`, `NSFaceIDUsageDescription` added), then
  New password + Confirm password with Create account's rules. Cancelling stays on the screen with no error. No screen lock:
  "Set a screen lock in your device Settings first, then try again." Save goes through `Repository.updatePassword`, which
  writes only the hash and salt. Back to sign-in, which clears a typed password and its error; toast "Password updated".
- **Delete account**: the non-sync note reads "Everything is stored on this device, so once it's deleted it can't be recovered."
- **Report quality copy** (`features.reportCopy` = false, `ChecklistConfig.reportCopyEnabled`): Settings row "Not active yet",
  On/Off locked on Off, note "Not active yet. Sending a copy needs the VIMS server, so no copies are being sent." The stored
  On/Off is kept; the address can still be edited and is optional while inactive; toast "Address saved. No copies are being
  sent yet." The server wording stays behind the flag.
- **Share sheet note** without Mail no longer says "emailed through VIMS".
- DEBUG: `-writeLegacyFixture` (JSON files for testing the legacy migration on a Release build), `-resetAuth ok|cancel|nolock|failed`
  (Reset password skips the system prompt; a simulator always reports a screen lock, so `nolock` is the only way to see that message there).
- Verified on throwaway iPhone 17 Pro simulators, Release build. Fresh install: empty sign-in, no demo account, none seeded after deleting
  the only account and relaunching. 0.28.0 (29) Debug upgraded in place: store byte-identical at first launch, demo signs in with its typed
  password, 4 inspections. Reset through real `LAContext`: passcode sheet shown and left with Home (no error), Face ID sheet with a
  simulated no-match, Cancel (no error), and a simulated match (`notifyutil com.apple.BiometricKit_Sim.pearl.match`). The store diff shows only the
  hash and salt changed. Legacy JSON (no session, no owner) migrated and signed in. Not tested: typing a passcode into the prompt, a
  real device, iPad. The simulator always reports a screen lock, so the no-lock message was seen only with Debug `-resetAuth nolock`.
  Screenshots `screenshots/nov4-*.png`.

### iOS 0.30.0 (31) — in-app subscriptions (shared v1.18.0)

StoreKit 2 replaces the simulated Square subscription. No server: the App Store bills and reports status.

- **Service** (`Services/StoreKitService.swift`, `AppStore.purchases`): products from `subscription.store.ios`, `purchase` (pending and
  cancelled are not errors; unverified unlocks nothing and stays unfinished), `Transaction.updates` from launch, `Transaction.unfinished`,
  `Product.SubscriptionInfo.status` + `Transaction.currentEntitlements`, `finish()`, `AppStore.sync()` for Restore Purchases,
  `AppStore.showManageSubscriptions`. The app's own `AppStore` class shadows StoreKit's, so it is written `StoreKit.AppStore`. Status is
  refreshed at launch, on foreground, on reconnect, after a transaction (again 4 seconds later: the store's status lags a purchase by a
  couple of seconds, and a signed entitlement or the just-delivered transaction covers that gap), and when the paid period ends.
- **Access** (`AppStore.canStartNewInspection`): verified owner code, device trial running, active subscription (including grace and billing
  retry), or at least one report credit. Otherwise New inspection goes to the plans screen. Nothing blocks opening, editing, exporting or
  emailing what is saved. A subscription belongs to the Apple Account, so it covers every VIMS account on the device, as credits do.
- **Simulated subscriptions**: `SubscriptionState` no longer has `active`, the card or refund fields. Old JSON still decodes (unknown keys are
  ignored) and the next save drops them.
- **Offline** (`StoreSubscriptionStatus`, Keychain `DeviceVault`): the last verified status holds until expiry + 7 days when the store can't be
  asked; a store that answers replaces it. A signed unexpired transaction counts as verified with no connection.
- **Report credits** (`ReportCreditLedger`, Keychain, so a reinstall keeps them; consumables can't be restored): the credit is saved first, then
  the transaction is finished; transaction IDs make a redelivery count once. First report with no subscription and no trial uses one, after
  the PDF is saved. `insp.report != nil` = free to regenerate. With no credit, `ReportView` offers the purchase. "Preview report format" stays
  readable but has no Share button while the report still needs a credit.
- **Plans screen** (`SubscribeView`), **Plan & billing** (`BillingView`), read-only **Plans & pricing** (`features.planEditing` false; the editor is
  behind the flag). Card form, card on file, seats, cancel / undo and refund text are deleted. Unused card validators remain in `Validation.swift`.
- **`features.companyJoin` false**: no Join on sign-in, no join code, no extra-inspector price (code behind the flag). Inspectors keeps the team list,
  Make admin / Make owner / Remove for accounts on this device; an old invite with no account shows "No account on this device" and can only be
  removed; Add inspector is hidden, since nobody added could ever sign in.
- **Master admin code** (`OwnerCode`, `OwnerVerification`, `support.ownerCode`): `PlatformOwner.isOwner` now means listed AND verified, so every caller
  respects it; `isListed` drives the Settings row. Flag: Keychain, by email, this device only; Delete account removes it.
- **Build configurations**: `Store` (copy of Release, `com.vims.ios`), shared scheme `VIMS Store`. `VIMS-Debug.entitlements` (Debug only) adds
  `get-task-allow`: without it the simulator's StoreKit testing rejects a build with no signing team ("not installed for development").
- **Privacy manifest** `VIMS/PrivacyInfo.xcprivacy`: no tracking, nothing collected, UserDefaults reason CA92.1. StoreKit needs no Info.plist key.
- **Testing without Xcode's Run button**: Xcode applies the scheme's StoreKit configuration only when it launches the app itself, so DEBUG has
  `DebugStoreLab` (loads `SKTestSession` from the simulator runtime; expire, renew, refund, billing retry, grace, Ask to Buy, accelerated time):

  ```bash
  P=/Applications/Xcode.app/Contents/Developer/Platforms/iPhoneSimulator.platform/Developer/Library
  SIMCTL_CHILD_DYLD_FRAMEWORK_PATH=$P/Frameworks:$P/PrivateFrameworks xcrun simctl launch --terminate-running-process <device> \
    com.vims.app -storeKitLab "$PWD/VIMS.storekit" -noSplash -noVideo
  # commands go in <data container>/Documents/storelab-cmd.txt, results in storelab-out.txt (see DebugStoreLab.run)
  xcodebuild test -project VIMS.xcodeproj -scheme VIMS -destination 'platform=iOS Simulator,name=<device>' \
    -only-testing:VIMSUITests/StorePurchaseUITests -derivedDataPath build/DerivedData
  ```

  Once a session has run on a simulator, `storekitd` keeps using its configuration for that bundle ID, even with no lab. To see the no-products state,
  use an erased simulator. Transaction IDs restart after `-storeKitClear`, so also pass `-resetStoreVault` or the credit ledger treats them as seen.

### iOS 0.31.0 (32) — client Nov 4 (shared v1.19.0)

- **Step 1**: the "Inspection agreement: View" row is gone (the state's rule card stays). `OptionalTimeField` "Time of walk through" under Time: "Not set" until
  chosen (wheel in a sheet / iPad popover, Cancel sets nothing, x clears), stored in `fields` only when set. `LicenseStateField` "License state" beside Inspector License #,
  clearable, a USPS code in `fields`. A new draft takes it from Company profile > License state (`CompanyProfile.licenseState`, optional so an older company decodes).
- **Step 2**: chips per `structureTypes`. `Inspection.wizardStructure` shows a saved 'Mobile / Manufactured' on the Mobile Home chip; the stored value stays until someone picks a
  type, and tapping the highlighted Mobile Home counts as picking it (`ChipGroup.onReselect`).
- **Step 3**: Exterior areas without Chimney, no Utility & systems.
- **Step 4** (`Views/Inspection/FeesStepView.swift`, `wizard.fees`): chip + $ box pairs, one per row on phones, two on tablets; a chip too long for half the column takes its own
  row. `InspectionFees` (optional on `Inspection`, nil unless something is typed): strings as typed, summed as `Decimal`. Above 0 selects; deselect clears; a locked utility's box
  is empty and disabled, its amount kept but not counted or printed, and it comes back on unlock. The keystroke filter can't exceed 99,999.99 or 2 decimals, so amounts never
  block; a lone "." is dropped on Next / Build.
- **Chimney** (`_chimneyAbout`, `_wizardVsChecklistOrder`): `Inspection.hasChimney` reads `exterior` or `utilities`; new ones go in `utilities`, saved ones stay in `exterior`.
  `ChecklistCatalog.selected` builds from `checklistBuilder.checklistOrder` (Tests Only too), so moving chips moves no section and Chimney appears once under Property Exterior.
- **AgreementFill** per `agreementPrefill`: license state, never the inspection state; walk-through; fee lines by `fee` key; blanks stay at zero (an option selected at 0 is ticked
  with its amount blank); locked utilities neither ticked nor printed; a saved exterior Chimney ticks Chimney $. A label ending in "$" owns only the blank right after it, so
  `Chimney $` can't touch "Component Roof ☐ Chimney ☐" and a company text that lost a blank can't fill the next fee's.
- **Agreement boxes** (`_boxDrawing`): the ☒ font character was thin at 8.6 pt beside ☐, so both are now shapes: SF Symbols in the viewer (VoiceOver says "checked" / "not
  checked"), `AgreementPDF.drawBoxes` in the PDF over invisible ☐ / ☒ characters, so copy and search still work. Ticked = solid dark square with a white X.
- **Entry point**: wizard step 4 "View Pre-filled Inspection Agreement"; the inspection-screen row stays.
- **Testing**: `VIMSUITests/Nov5WizardUITests`; DEBUG `-nov5Wizard`, `-nov5Agreement`, `-nov5Struct S`, `-nov5Status` (NOV5TEST lines), `-nov5WritePDF` (`App/DebugNov5.swift`). Build the
  Debug app with normal signing for store tests: `CODE_SIGNING_ALLOWED=NO` drops `get-task-allow` and the lab's products won't load.

### iOS 0.32.0 (33) — client Nov 6 (shared v1.20.0)

- **Step 3 counts** (`wizard.roomCounts`, `_roomCountsAbout`): Kitchen, HVAC Units, Water Heaters, Electrical Panels, 12 at most, in the existing `counts` map (no schema change).
  `Inspection.roomCount` is the one reader (wizard, builder, report): a saved inspection with no value reads 1 (Kitchen: 1 with its chip, 0 without), so its checklist doesn't move.
  `setRoomCount` / `setRooms` keep the Kitchen stepper and chip mirrored. The four steppers lock with `areasLockedTypes`; Bedrooms, Bathrooms and Hallways stay editable.
- **Builder tokens** (`checklistBuilder._notes`): `Base×key!` = Base, Base 2…; `Base×key#` = Base #2…; `baseName` also strips ` #n`, so number, photos, Manage checklist edits and
  saved checklists follow the base section. Answers, photos, findings and status are keyed by the full name, so each copy has its own. Lowering a count on Update checklist works as
  for Bathroom (off the checklist, data kept, back when raised). `buildGroups` lists a name once (a company's custom "Electrical 2" and a second panel).
- **Report order**: section number, then name as before (`sortedForReport`), so existing sections keep their place. Copies stay in number order and Cooling System #n sorts right after Outside Utilities.
- **Agreement**: Texas and Tests Only boxes; the Wind Mitigation test ticks both of its boxes. **EULA** 2026-11-06 (re-accept), **Summer cover** swapped, no code.
- **Testing**: `VIMSUITests/Nov6CountsUITests`; DEBUG `-nov6Wizard`, `-nov6Agreement TYPE`, `-nov6Fill`, `-nov6Status` (NOV6TEST lines) in `App/DebugNov6.swift`.

### iOS 0.36.0 (37) — client Nov 11 (shared v1.23.0)

- **Counts at 0** (`wizard.roomCounts` min 0, `_roomCountsAbout`): HVAC Units, Water Heaters and Electrical Panels go down to 0 like Kitchen. At 0 the `×n!` token adds no
  section and `×n#` no Cooling System copy, so HVAC Mechanical / Water Heater / Electrical are left out of the checklist, progress and report (Outside Utilities stays).
  `Inspection.roomCount`: a stored value reads as stored (0 is 0); a missing value still reads 1 (`locksWithAreas`), so inspections saved before 0.32.0 keep their checklist.
  Defaults stay 1. Lowering to 0 on Update checklist works as for Bathroom: off the checklist, answers / photos / findings / status kept, back when raised. Report Property
  Information prints the count as read (0). Phase / Texas / 4 Point / Tests Only layouts ignore the counts.
- **Day-of cancellation fee (%)** (`agreementPrefill._cancellationFeeAbout`): optional `CompanyProfile.cancellationFeePercent` (Int, 0 – 100), same pattern as License state:
  Company profile field below the agreement card (number pad, `NumberLimits.percent`, "Enter a number up to 100", blank allowed), read-only row "25%" for non-admins.
  `AgreementFill.make(cancellationFeePercent:)` fills the closing line 'a fee totaling' with the number only ("a fee totaling 25% of the amount…"); nil leaves the underscores,
  a company text without the wording is skipped. No per-inspection field. Optional key, so a stored company decodes unchanged; no SwiftData migration.
- **Testing**: `VIMSUITests/Nov11UITests` (`testUpgradeSetCompanyProfile` runs on the earlier build before an in-place upgrade); DEBUG `-nov11Zero`, `-nov11Fee N|clear`,
  `-nov11Status` (NOV11TEST lines) in `App/DebugNov11.swift`. NOV6TEST "stored 0 reads 0" replaces "stored 0 still reads 1"; Nov6CountsUITests expects all four minus buttons enabled at 1.

### iOS 0.37.0 (38) — client Nov 13 (shared v1.24.0)

- **Out of service area surcharge** (`wizard.fees.surcharge`, client screen print): wizard step 4 gets a typed "Out of service area surcharge $" box on its own row right
  above Inspection Fee (phones: its own row in the list; tablets: left column, right half empty, as the screen print). Same `FeeAmountBox` and `InspectionFees.limits` as
  Inspection Fee, optional, never selects an option and isn't locked by `areasLockedTypes`. Stored as optional `InspectionFees.surcharge` next to `inspectionFee` in the
  inspection payload: fees saved by 0.36.0 decode with none and encode with the same keys, so no SwiftData migration. A lone "." is dropped on Next / Build.
- **Total Cost of Inspection** = Inspection Fee + Bundled Secondary Testing + surcharge (`Inspection.totalFees`). Bundled is unchanged.
- **Agreement** (`agreementPrefill.lines`, `_surchargeAbout`): `AgreementFill.Source.surcharge` fills the new header line "Out of service area surcharge $__________"
  (2 decimals with commas, blank at zero); Total Amount Due includes it. The form block is locked VIMS text, so an edited agreement shows the line too; a form without the
  line is skipped. Viewer and PDF draw it like the other form lines. Fees still never appear in the report.
- **Testing**: `VIMSUITests/Nov13UITests` (`testClientCaseStep4`: surcharge 75, fee 400, Radon 150 → $625.00 and the viewer line; `testEditAgreementShowsLine`); DEBUG
  `-nov13Wizard`, `-nov13Fees`, `-nov13Status` (NOV13TEST lines), `-nov13WritePDF` in `App/DebugNov13.swift`.

### iOS 0.41.0 (43) — client Nov 30 (shared v1.28.0)

- **Checklist changes** come from the data (`_nov30About`, 24 of the 27 items). Saved answers keep reading right (`Data/Nov30Legacy.swift`, applied in
  `SectionAnswers.migratingLegacy`, so the section screen and the report agree; moves are saved with the next edit, nothing in the stored format changes):
  - `replaces` on a question (not only countChoice): Driveway "Condition" replaces "Cracked / Buckling" (old Yes / No has no equivalent: kept under its old key, unshown);
    the room pages' "Sub floor" block replaces the old single "Sub Floor" (an old option becomes a one-item list; old "Possible multiple layers" answers that item Yes).
  - Single → multi (Walk Ways "Condition", "Sub Floor" › "Sub floor"): an old answer that is still an option already reads as a one-item list; one that isn't
    ("Some Cracks", "Lifting") is not shown or printed and is kept aside under `<key>#v1.27`.
  - Plumbing "Leak Detection" → "Leak Detection System": answers keyed by the old header move to the new one (`Nov30Legacy.headerRenames`; a header `renamedFrom` works too).
  - Removed items (per-page "Overall condition" in High Detail except Outside Utilities / Cooling System, Bedroom "Du-plex", Walk Ways "Sections Missing" /
    "Any Displacement") stop showing and printing; their answers stay stored.
  - Company checklist copies: a replaced question is swapped in place under the same header (Driveway) or dropped once the new block is there (Sub Floor); the renamed
    header and the single → multi items follow (`ChecklistCatalog.syncingJSONChanges` / `swappingReplaced` / `droppingReplaced`).
- **Decimals**: Radon "Measured level" uses the item's `decimals` (High Detail 2, e.g. 0.25); IAQ readings' level uses `airReading` `decimals` (3, e.g. 0.653) via
  `NumberLimits.airReading(_:)` (no `decimals` = open, as before).
- **Date of walk through** (wizard step 1, optional, data-driven like Time of walk through): an optional date box beside the time ("Inspection date" when blank, wheel,
  clear ×), stored as "yyyy-MM-dd" in `fields` only when set. The agreement's "Time of walk through" blank prints "Dec 1, 2026 2:15 PM" when it isn't the inspection
  date (`Inspection.walkThroughOtherDate`), the time alone otherwise.
- **Camera loop**: a photo taken with the camera opens the markup with **Done** (save, back to the checklist) and **Save & next photo** (save, the camera opens again for
  the same category). Cancel on that reopened camera also goes back to the checklist. Library / Files photos keep Save markup / Save & return.
- **Summary follows a finding's current category**: flagging a photo (or an item's Concern) that already has a finding changes that finding (category, comments, same
  place) instead of adding a second one; the sheet opens on its category with "Update finding". Inspections saved before 0.41.0 drop a photo's older findings in another
  category on load (`Inspection.droppingSupersededPhotoFindings`), so a regenerated report lists it once. A plain "Flag a finding" still adds a new one.
- **Testing**: `VIMSUITests/Nov30UITests` (camera loop with the DEBUG stand-in camera, walk-through date, re-flag → one Summary entry); DEBUG `-nov30Seed` (an inspection
  stored the way 0.40.1 stored it; the same seed was run on a 0.40.1 build before the in-place upgrade), `-nov30Status` (NOV30TEST lines), `-fakeCamera` in
  `App/DebugNov30.swift`.

### iOS 0.41.2 (45) — report PDF photos compressed for email

- **Why**: Gmail on the client's phone moves an attachment over 25 MB to Google Drive. Report photos were drawn from decoded bitmaps, so
  `UIGraphicsPDFRenderer` embedded each one as a raw bitmap, Flate-compressed (~1.4 MB a grid photo, 4.3 MB the cover): a High Detail report with 200 photos was 278 MB.
- **Now** (`ReportPhotoCache` in `Report/ReportRenderer.swift`, used by the cover, the section photo pages and the Texas / 4-Point picture grid): each photo is
  cut to the part its box shows, scaled to 200 ppi for the box's printed size (cover 240 ppi; never past the stored photo's pixels), encoded as JPEG
  (quality 0.65, cover 0.8; a photo over 0.3 bytes/pixel is encoded again lower) and drawn from that JPEG data, so the PDF embeds the JPEG itself (DCT).
  A grid photo is 719×446 px, ~85 KB. Text and lines stay vector; markup is burned into the stored photo and shrinks with it (still legible at 2× zoom).
  Stored photos are not changed; the JPEGs live only for one render.
- **Sizes** (High Detail, camera-like test photos stored at ~700 KB each): 50 photos 73.7 MB → 5.1 MB; 200 photos 278.3 MB → 16.4 MB.
- **Testing**: DEBUG `-pdfSizeTest N [-pdfSizeType TYPE] [-pdfSizeExit]` with `-skipLogin` (seeds N photos once, prints PDFSIZE lines, writes
  Documents/pdfsize-N.pdf) in `App/DebugPdfSize.swift`; `-reportPhotoPPI`, `-reportPhotoQuality`, `-reportCoverPPI`, `-reportCoverQuality`,
  `-reportPhotoMaxBPP` try other values in a DEBUG build.

### iOS 0.42.0 (46) — client Dec 2 (shared v1.29.0)

- **Roof**: "Build Restrictions" (High) / "Build restrictions" (Standard) reason, and Install Workmanship / Age (/ Remaining life) moved up after No. Layers
  (High) or Roof Material (Standard) — data only. High Detail moved them out of the "Parapet" sub-header, which changes their answer keys: saved answers move
  with them (`Dec2Legacy.movedItems`, `SectionAnswers.migratingMovedItems`).
- **Item `note`** (moisture readings: "14% or less is considered dry."): generic on any item. The section screen shows it under the question and above the input
  (12.5 pt, `VC.ink3`, 5.3:1 on white); the report prints it under the answer (7.6 pt, muted). `ItemDef.note` / `noteText`, `ReportRow.note`.
- **Attic (High) sheathing**: "Roof Sheathing" holds the new "Sheathing type" (multi); "Roof Sheathing Condition" holds "Roof sheathing condition"
  (`renamedFrom: "Roof sheathing"`). Both the question and its sub-header changed, so `migratingRenamed` now also takes the one stored answer for the old label under
  another sub-header the current list no longer has. "Sheathing type" has no `renamedFrom` and never takes the old answer; a condition answered since is never overwritten.
- **`warnOptions`** (panel brands with a permanent recall): a red electrical-hazard mark (white triangle, red outline, red lightning bolt) drawn in code
  (`Theme/RecallMark.swift`, no image asset) at the right-hand side inside the option button; VoiceOver reads "<brand>, Recall warning". The report prints the same
  vector mark after each warned option (`Report/MarkedAnswer.swift`: TextKit layout with a clear "▲" + kern reserving the space, so text wraps like any answer and the
  PDF text layer reads "Zinsco/GTE ▲"). `ReportRow.marks` holds the offsets.
- **`optionRenames`** ("Zinsco" → "Zinsco/GTE"; Standard "Zinsco ⚠" / "Federal Pacific ⚠" → "Zinsco/GTE" / "Federal Pacific"): `migratingOptionRenames` reads a saved
  old option as the new one (shown selected, printed, and saved in the new form with the next save; an old + new pair is listed once).
- All of this runs in `SectionAnswers.migratingLegacy` (`Data/Dec2Legacy.swift`), like the Nov 30 moves, so the section screen and the report agree and the stored
  format is unchanged. Company checklist copies (`ChecklistCatalog.syncingDec2`, per depth list): moved items move, matching items pick up `note` / `warnOptions` /
  `optionRenames` and get their options renamed; new JSON options (Stab-Lok, Challenger) are not added to an admin's edited list (same as earlier rounds).
- **Testing**: `VIMSUITests/Dec2UITests` (moisture note position, panel brand marks and old Zinsco selected at both depths, Attic sheathing); DEBUG `-dec2Seed`
  (two inspections stored the way 0.41.x stored them; `-dec2Standard` opens the Standard one) and `-dec2Status` (DEC2TEST lines, including the generated PDF's text) in
  `App/DebugDec2.swift`. Verified on a throwaway iPhone 17 simulator by upgrading a real 0.41.2 (45) build seeded with `-dec2Seed` in place: `failures=0`.

### iOS 0.42.1 (47) — Roof "Builder Restrictions" (shared v1.29.1)

- Client Dec 4 spelling fix: the Roof reason is "Builder Restrictions" (High) / "Builder restrictions" (Standard), not "Build …". Data only: the JSON's
  `optionRenames` carries an answer saved by 0.42.0 through `migratingOptionRenames` (shown selected, printed and saved with the new text); company copies get
  the option renamed (`ChecklistCatalog.syncingDec2`). `-dec2Status` checks the new text.

### iOS 0.42.2 (48) — one amp list (shared v1.29.2)

- Client Dec 6: Outside Utilities "AMP rating" (High) and Electrical "Amp load" (both depths) offer 60, 100, 125, 150, 200, 200+. Data only. A saved "400"
  reads as "200+" through the JSON's `optionRenames` (`migratingOptionRenames`); a saved "Other" / "Not visible" is kept and printed as saved. `-dec2Status`
  checks the three lists. Verified on a throwaway iPhone 17 simulator with `-skipLogin -screen section -dec2Seed -dec2Status`: 40 PASS, `failures=0`.

### iOS 0.42.3 (49) — "Unable to determine amperage" (shared v1.29.3)

- Client Dec 6 (later): every amp list ends with "Unable to determine amperage" (the old "Not visible", reworded), at both depths; the JSON's `optionRenames`
  carries a saved Electrical "Not visible" / "Listing not visible" to it. `-dec2Status` checks the lists: 40 PASS, `failures=0` on a throwaway iPhone 17 simulator.

### iOS 0.42.4 (50) — Outside Utilities amp list matches Electrical (shared v1.29.4)

- Client Dec 7: the Standard Outside Utilities "AMP Rating" offers the amp list; new item flag `optionsReplace` makes an inspection's saved list
  (`Inspection.savedSections`, `ChecklistCatalog.replacingOptions`) take the current options; answers kept; company copies unchanged.
  `-dec2Status` checks both: 41 PASS, `failures=0` on a throwaway iPhone 17 simulator; Standard Outside Utilities screenshot checked.

### iOS 0.42.5 (51) — full-quality report photos + report email notice (shared v1.30.0)

- Client Dec 7: reports go out at full photo quality again (sent as a mail link when too big to attach). `reportDelivery.photos` = "full"
  (`ChecklistConfig.fullQualityReportPhotos` → `ReportData.fullQualityPhotos` → `ReportPhotoCache(full:)`): each photo is downsampled to
  900 px (photo pages) / 700 px (form pictures) / 1,800 px (cover) as before 0.41.2, cropped to its box and drawn as a bitmap. "compressed" or
  missing = the 0.41.2 JPEG path, kept. `-pdfSizeTest 20` on a throwaway iPhone 17: full 27.95 MB (~1.4 MB a photo), `-pdfCompressed` 2.80 MB.
- `reportDelivery.emailNotice` goes after the report email's signature (`ReportMailDraft.make(notice:)`, blank line before it).
  `-dec2Status` adds four Dec 7 checks: 45 PASS, `failures=0`.
  Shared v1.30.1 (client Dec 7, later): notice reads "…real estate agent only (In NH the buyer only). It should not…" (data only).
