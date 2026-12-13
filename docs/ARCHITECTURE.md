# Architecture

A guided tour of how Journey is put together, for contributors. For setup and keys see the
[README](../README.md), and for how to send changes see [CONTRIBUTING.md](../CONTRIBUTING.md).

## Contents

- [Overview](#overview)
- [Layers](#layers)
- [App start-up and dependency injection](#app-start-up-and-dependency-injection)
- [Navigation](#navigation)
- [State and data flow](#state-and-data-flow)
- [Data sources](#data-sources)
- [Persistence](#persistence)
- [Fares](#fares)
- [myki](#myki)
- [Live vehicle tracking](#live-vehicle-tracking)
- [Journeys on maps](#journeys-on-maps)
- [Favourites, commutes and nearby](#favourites-commutes-and-nearby)
- [Crowding](#crowding)
- [Tracking notification and widget](#tracking-notification-and-widget)
- [Stop alerts](#stop-alerts)
- [In-app updates](#in-app-updates)
- [Essentials island provider](#essentials-island-provider)
- [UI system](#ui-system)
- [Testing](#testing)
- [Build notes](#build-notes)
- [Live position stream, speed and carriages](#live-position-stream-speed-and-carriages)
- [Infrastructure and boom gates](#infrastructure-and-boom-gates)
- [Map stops layer](#map-stops-layer)
- [Garmin watch](#garmin-watch)

## Overview

Journey is a **single-module, single-activity** Android app written in Kotlin with Jetpack Compose and
Material 3 Expressive. It has no backend: it talks directly to a few public services and keeps everything else
on the device.

```mermaid
flowchart LR
    subgraph Device
        UI[Compose UI<br/>screens and components] --> VM[ViewModels<br/>StateFlow]
        VM --> Repos[Repositories<br/>and managers]
        Repos --> Store[(DataStore<br/>settings, favourites,<br/>places, mykis, fares)]
        Service[Tracking service<br/>widget, island] --> Repos
    end
    Repos -- "HMAC-signed REST" --> PTV[PTV Timetable API v3]
    Repos -- REST --> Transitous[Transitous / MOTIS]
    UI -- tiles --> Mapbox[Mapbox]
    Service -- "AIDL (IPC)" --> Essentials[Essentials island host]
```

## Layers

| Layer | Package (`com.ssethhyy.journey.…`) | Responsibility |
|---|---|---|
| UI | `ui.screens`, `ui.components`, `ui.theme`, `ui.navigation` | Composables, theme, navigation keys |
| State | `*ViewModel` classes next to each screen | Turn repository flows into screen state |
| Domain logic | `data.fare`, `data.model` (`TripProgress`), `data.myki` (`MykiLedger`, `ProfileStats`), `tracking` | Pure Kotlin that's easy to unit test |
| Data | `data.api`, `data.planner`, `data.repository`, `data.location` | Network clients, caches, DataStore repositories |
| Integrations | `island`, `widget`, `tracking` | Essentials island, Glance widget, live notification |

Rule of thumb: **business rules live in plain Kotlin objects** (no Android types), screens only draw state, and
only repositories and clients touch the network or disk.

## App start-up and dependency injection

`JourneyApp` creates an `AppContainer`, a small hand-written container that owns the singletons (settings,
favourites, places, myki and fare repositories, the PTV and planner clients, the tracking and myki managers).
Screens get it with `context.appContainer`, and ViewModels are created with `appViewModel { MyViewModel(it) }`.

There's no DI framework on purpose: the graph is small, and tests can swap pieces by subclassing the app
(`TestJourneyApp` points the clients at a local fake server).

## Navigation

[Navigation 3](https://developer.android.com/guide/navigation/navigation-3) with typed keys
(`ui/navigation/Navigation.kt`). `HomeKey` hosts the three tabs (For You, Plan, Map) in a pager with the floating
navigation bar; every other screen is a key (`StopDetailKey`, `TripKey`, `JourneyDetailKey`, `MykiWalletKey`,
`ProfileKey`, `FaresKey`, …) pushed on the back stack through a `Navigator`. Deep links (a low-balance
notification, the widget, the island's settings gear) are turned into the same keys in `MainActivity`.

## State and data flow

```text
repository Flow  ──►  ViewModel (stateIn → StateFlow)  ──►  collectAsStateWithLifecycle  ──►  composable
        ▲                                                                                        │
        └──────────────────────────── ViewModel functions ◄──────────── events (lambdas) ◄───────┘
```

Loading is modelled with `LoadState` (`Loading` / `Error` / `Success`) so screens render skeletons, errors with a
retry, and stale data when a refresh fails.

## Data sources

### PTV Timetable API v3 (`data.api`)

- Every request is signed: the path and query (plus `devid`) is HMAC-SHA1'd with your API key and appended as
  `signature`. See `PtvSigner`.
- DTOs (`PtvDtos`) are lenient and mappers (`PtvMappers`) turn them into domain models, because the real data is
  messy. Both are covered by tests.
- `PtvRepository` adds short-lived `TtlCache`s so screens don't hammer the API, and fetches fare zones
  (`stop_ticket`) for the fare engine.
- The credentials come from `.env` at build time (baked into `BuildConfig`) or from *Settings → API access*,
  which wins when set.

### Journey planner (`data.planner`)

A client for [Transitous](https://transitous.org) (MOTIS `/api/v1/plan` and `/geocode`). Results are mapped to
`Journey` / `JourneyLeg` with decoded polylines. `JourneyRepository` remembers the request each journey came from
so the detail screen can **re-plan** it for live updates.

Place search is limited by `SearchRegion` (Victoria by default, or Australia, chosen in *Settings → Map*): results
are ranked from the user's location or Melbourne, and dropped unless they fall inside the region's box **and** the
state or country the geocoder reports matches. The Map tab's camera is bounded to the same box.

### Transport Victoria Open Data (`data.crowding`)

Optional GTFS Realtime vehicle-position feeds, read with a free key in the `KeyID` header and parsed by a small
hand-written protobuf reader (`GtfsRealtime`). See [Crowding](#crowding).

### Weather (`data.weather`)

`WeatherApi` asks one of three providers for current conditions in metric units: OpenWeatherMap (`/data/2.5/weather`,
the default), WeatherAPI.com (`/v1/forecast.json`, for today's high and low too) or Open-Meteo (`/v1/forecast`, no
key). `WeatherParsers` maps each response, and each provider's condition codes, to one `WeatherNow`.
`WeatherRepository` picks the key (the user's own for that provider, else, for the default provider only, the
`WEATHER_KEY` built from `.env`), uses the last known location or Melbourne, and caches a reading for 15 minutes.

### GitHub Releases (`data.update`)

The public GitHub API, read without a key, for the in-app updater. See [In-app updates](#in-app-updates).

## Persistence

Everything is stored with Jetpack DataStore (JSON in preferences): settings, favourites, places, mykis and trip
history, and fare edits.

Settings are typed definitions in `Prefs` (`BoolPref`, `IntPref` with a range, `StringPref`, `EnumPref`, `ModesPref`,
`StringListPref`), each knowing its DataStore key, default and how to read and write itself. `SettingsRepository`
offers `flow(pref)`, `get(pref)`, `set(pref, value)` and a `SettingsSnapshot` of them all, and still builds the
`AppSettings` snapshot most screens read. The Settings page is data: `SettingsCategory` (the sections, in order),
`SettingsCatalog` (each section's rows as Toggle, Choice, Slider, TextInput, Modes, Action, Info or Custom items) and
`SettingsRenderer`, which draws each kind of row once. `SettingsScreen` only owns what needs the page (file pickers,
the clear dialog, update checks), run through `SettingsJob`. The widget's order and contents are `WidgetPrefs`, applied
by `WidgetSnapshotBuilder` and redrawn whenever they change. Map tiles go in Mapbox's own disk cache (the default `TileStore`), which `JourneyApp`
limits to 200 MB.

API responses are kept in memory by `TtlCache` (in `PtvRepository`). Besides its time to live it shares one request
between callers asking for the same key at once, and a forced reload within `minForceAgeMs` of the last fetch reuses
it, so a refresh straight after loading costs nothing. Departures live 20 s (forced reloads at most every 8 s),
nearby stops 10 minutes, disruptions 5 minutes. Each store has a repository exposing a `Flow`, and the encode/decode and list logic
(`PlacesCodec`, `MykiLedger`, `FareConfigs`) is pure so it can be tested without Android.

## Fares

`data.fare` turns "I went from A to B" into "that costs $X on this myki today".

- **`FareModels.kt`** holds the data: `FareTable` (prices per fare class), `FareRule` (discounts) and
  `VicHolidays`. `FareDefaults` has the app's built-in values (the 2026 prices, the half-price period, free
  travel for under-18s, Seniors weekends, Early Bird).
- **`FareEngine.quote`** is a pure function. For a trip (legs with zones) and the day's earlier trips on that myki
  it applies, in order: the **Free Tram Zone**, the **best discount rule**, the **2-hour window** (a trip inside it
  is covered, a zone upgrade pays only the difference), then the **daily cap** (weekend and public-holiday caps
  included). The myki "day" runs 3 am to 3 am Melbourne time. Prices are rounded down to 5 cents after a discount.
- **Zones** come from PTV's stop data (`StopFare`), resolved by `MykiManager` for the stops of a journey or the ones a
  user picks. The user can override the zone before logging.
- **`FareConfigRepository`** stores only what the user changed: edited prices, switched-off built-in rules and
  custom rules. Built-in rules follow the app's defaults, so updating `FareDefaults` in a new release reaches users.
- After each 1 January the app asks the user to confirm prices (`FareConfigs.needsReview`).

### Updating fares or discounts

1. Edit `FareDefaults.table` / `FareDefaults.rules` / `VicHolidays` in `FareModels.kt`.
2. Add tests in `FareEngineTest` / `MykiFaresTest`, then run `./gradlew :app:testDebugUnitTest`.
3. Link the official source in your PR and add a line to the changelog.

## myki

- **`Myki.kt`** has the models (`MykiCard`, `MykiActivity`, `MykiTripRecord`), card-number rules (15 digits, prefix
  `308425`, Luhn check digit), `MykiLedger` (pure list operations: default card, deductions, top ups, low-balance
  state) and `MykiRepository`.
- **`MykiManager`** is the only thing that changes a balance, so the **low-balance notification** fires whichever
  way the balance moved. It also builds fare trips from journeys and picked stops.
- **`MykiNfc`** reads the card number over NFC (DESFire application `0x11F2`, file `0x0F`). A myki's balance and trips
  are locked on the card and can't be read, so balances are entered by the user and adjusted by logged trips.
- **`ProfileStatsCalculator`** derives the profile page's numbers from logged trips.
- **`MykiCardFace`** draws the card from Open Transit's myki assets (vector drawables `myki_card_pattern`,
  `myki_wordmark`, `myki_ptv_logo`, all white and tinted) in `MykiCardColours`: wallpaper colours when
  `LocalWallpaperColours` is true (set by `JourneyTheme`), otherwise the real card's charcoal and green.
- **`AddMykiSheet`** opens on a scan step with `MykiNfcAnimation` (Open Transit's `mykiNFC` Lottie, `res/raw/myki_nfc.json`,
  recoloured with Lottie dynamic properties). The wallet's `MykiScanEffect` does the reading; a number read, or
  "Add manually", switches the sheet to the details step.

## Live vehicle tracking

The trip screen requests a run's stopping pattern with `expand=All`, which includes the vehicle's position.

- `TripProgress.locate` projects the vehicle onto the line through the stops (nearest segment, fraction, "at a stop"
  within about 90 m) and `TripProgress.bestPath` picks the route geopath that fits the stops.
- `TripProgress.window` shortens the stop list around you and the vehicle.
- `TripMap` draws the route, stops and an animated vehicle marker. Positions older than five minutes (or past
  their expiry) are ignored. The pattern refreshes every 30 s (the position itself streams in; see below), with the route line fetched only once.
- Not every service shares its position, so the screen degrades to timetable and live-prediction times.

## Journeys on maps

`JourneyMapLayers` draws a planned journey the same way everywhere: one polyline per leg in its PTV mode colour
(walking white), each joined to the previous leg's end, a ringed dot at every change (`JourneyGeometry.changePoints`),
and start and end markers. All of it uses annotation groups with **emissive strength 1** so Mapbox Standard's night
lighting doesn't darken the colours.

- The journey page's map is fixed (gestures off) and opens the full view when tapped.
- `Navigator.showJourneyOnMap` hands a `JourneyMapRequest` to the Map tab, which draws the route over the main map
  and shows `JourneyMapPanel`. Choosing a leg fits the camera to it, using padding for the panels at the top and
  bottom (never leaving less than a third of the screen).
- Planner stops don't carry PTV stop ids, so `PtvRepository.findStop` (in `StopFinder`) matches the name and position
  against nearby PTV stops to open a stop page from a leg.
- Every map outside the Map tab is created with a `TextureView`: a `SurfaceView` can't be drawn through the app-wide
  edge blur.

## Favourites, commutes and nearby

- A `FavouriteStop` may carry `lines` (route and optional direction). Empty means every departure, as before. The
  star button calls `AppContainer.toggleFavourite`, which removes a favourite or opens `FavouritePickerHost` (drawn at
  the app root) to choose lines; `FavouriteChoices` builds the options from the stop's departures.
- `data.commute` learns commutes from planned trips (`CommuteLogic`: two separate occasions make a commute, with the
  usual hour when trips agree) and stores the user's own. `CommutesViewModel` plans each for "leave now" and picks a
  backup after the main trip.
- *Near you* on For You shares the Map tab's `NearbyViewModel`, so the location is looked up once.

## Route lines

`RouteLine` (in `data.model`) turns PTV geopaths into what every map draws. A route's geopath arrives as separate
pieces in no particular order (halves of a line, loop and depot variants), so `alongStops` builds a service's line stop
pair by stop pair: the shortest piece that passes within 200 m of both stops, cut between them, or two pieces whose
ends meet within 600 m; a pair with neither is drawn straight, and if under half the pairs follow a shape the curve is
used instead;
`smooth` rounds corners with Chaikin's method (one pass for dense shapes, two for sparse ones); `curveThrough` is a
Catmull-Rom curve through the stops for services PTV sent no shape for. `PtvRepository.stoppingPattern` tries the
pattern's own geopaths, then the route's (`routeDetails`, cached for hours), then the curve. The route page and
journey legs pass their shapes through `smooth` too.

## Map stops

`MapViewModel` draws each mode from its own zoom (`MapViewModel.minZoom`): V/Line always, trains from 9.5, trams from
12 and buses and night buses from 14. V/Line and train stops are loaded once for the whole network (one wide
`/v3/stops/location` call each around Melbourne, cached); trams and buses are loaded for the viewport when the camera
settles, capped at 15 km and 4 km. Each load asks for 30% more than the screen and is remembered for 15 minutes, so
panning or zooming within an area already loaded asks PTV nothing (a load that hit the result limit isn't remembered,
nor is anything after the marker cap trims stops). The flat Mapbox Standard style is used without 3D objects, and there is no
satellite style, to keep within the Mapbox free tier.

The Nearby panel (`NearbyPanel`) keeps its list height in a float that drags change directly, from 0 (collapsed)
through open (about three stops) to full screen (the height `MapScreen` gives it, less the header); letting go
springs it to the nearest of the three, or on in the direction of a fling. At full screen the departures of the stops
scrolled into view are loaded, the control pills fade away and Back returns it to open. Its list hands drags to the panel through a `NestedScrollConnection`. While it moves, `nearbyZoomScale` scales
the map's layer a little (peaking half-way, 1 at rest) around the middle of the visible map, and the camera only
re-centres once the panel has stopped moving.

## Service updates on stop and line pages

`serviceUpdates` (in `ui/components/ServiceUpdates.kt`) adds the card to the stop and line pages. `ServiceUpdateSplit`
splits the alerts with `ForYouDisruptions.matchesLevel` at `AppSettings.stopDisruptionLevel` (major only by default):
the card only appears when something matches, starts collapsed (`stopDisruptionsCollapsed`), and expanded lists the
matching alerts and then the rest under *Other updates*.

## For You widgets

- `ForYouLayout` (in `data.foryou`) holds the widget order, which widgets are collapsed, whether titles show, and each
  widget's config. `ForYouRepository` stores it as one JSON document in its own DataStore; a document that can't be
  read falls back to the default. The first layout is written from the old settings, so Near you stays off for people
  who had turned it off. Settings other screens share (the name, departures per stop, nearby count) stay in
  `AppSettings`.
- `FavouritesScreen` renders `layout.widgets` in order into one `LazyColumn`. Widgets that already spanned several
  list items (Favourites, Commutes, Near you) add their own items, with a `WidgetTitle` first when titles are on.
- `ForYouEditor` is edit mode. The drag is read on the whole list at the initial pointer pass, so it survives the
  dragged item moving and stops the list scrolling: the handle starts it at once, anywhere else after a long press.
  The lifted tile is drawn over the list at the finger; its slot in the list becomes a filled placeholder of the same
  size, and it swaps with a neighbour once its middle passes the neighbour's (from the lazy layout's own offsets, which
  don't move with animations). The list scrolls by itself near its edges. The order is saved once, on release.
- `ForYouDisruptions.select` picks what the Disruptions widget shows: by default current major disruptions (severe or
  major types, or titles that mention closures, replacement buses, suspensions or timetable changes) on the routes of
  favourite stops (only the chosen lines for a favourite limited to some) or naming a favourite stop.
- `ForYouHeader` is the Greeting widget, drawn from `for-you-page-top`: the temperature is Google Sans Flex at weight
  220, width 40 and optical size 144 (`FlexType.single`, sized by `WeatherSize`). One `progress` value (0 slim bar,
  1 open) drives every part of it: the temperature is laid out once at full size and scaled as a layer, and the
  greeting and date are measured once and shown at `progress` of their height and opacity. The bar centres the time
  between two equal-weight halves.
- With the Greeting first, `FavouritesScreen` pins the header above the list as the page's top bar (the top pill is
  hidden). A `NestedScrollConnection` on the list feeds scrolling into an `Animatable`: scrolling down shrinks the
  header before the list moves, a pull at the top of the list grows it, and on release it springs to 0 or 1 by
  position and fling. The scroll it takes is the open header's measured height less the bar's. The top of the list
  fades out under the header (`headerBlend`). A greeting further down the page stays an ordinary list item.

## Crowding

`CrowdingRepository` caches each feed for 30 s and matches the run's vehicle (PTV's carriage numbers or fleet number)
to the feed's vehicle or carriage ids, falling back to the nearest vehicle within 250 m. `CrowdingAlertPolicy`
decides when a tracked service has become busy enough to notify (once, and again only if it gets worse).
`AirConditioningCheck` reports what the fleet data and service alerts say; PTV publishes no live air conditioning
status.

## Tracking notification and widget

- `tracking.TrackingManager` polls the service or journey being tracked and exposes a status (title, detail,
  countdown chip, progress). `TrackingService` is a foreground service that posts the live notification
  (`ProgressStyle` on Android 16) and `TrackingUi` shows the in-app banner.
- `widget` is a Jetpack Glance widget with responsive layouts, refreshed by WorkManager and the manual refresh button.

## Home stays alive under pages

`MainActivity` draws `HomeScreen` beneath `NavDisplay` through `KeepAliveHome`; the `HomeKey` entry is see-through and
every other entry gets an opaque background from a `NavEntryDecorator`. While a page is on top, `KeepAliveHome` holds
the home screen's lifecycle at CREATED (so the Mapbox map stops rendering and lifecycle-aware refreshes pause), parks
its Back handlers on a dispatcher nothing presses, and hides it from touch and accessibility. `MapSheet` treats the
lifecycle starting again as coming back from its page.

## PTV disk cache

Outside tests, `PtvApi` uses `PtvHttpCache.client`: an OkHttp disk cache (20 MB in the cache folder) with a network
interceptor that rewrites PTV's cache headers on the paths `PtvCachePolicy` allows (lines, directions and their stops
for 7 days; nearby stops and stop details for a day). Live data is never cached. The in-memory `TtlCache`s in
`PtvRepository` still sit in front.

## Pace and "time to leave"

While you're still on your way to board (a tracked service, or a journey's next transit leg), `TrackingService` reads
the phone's location on each fetch when either setting is on. `PaceLogic` stretches the straight-line distance to the
stop by 1.3 for real streets. `pace` turns the speed needed, with 30 s spare, into a `Pace` shown first on the
notification (with a walking or running tracker icon). `leaveAt` gives the time to set off at 1.35 m/s with 60 s spare,
and the service posts a high-priority "time to leave" notification once per boarding.

## Live positions (GTFS Realtime)

`PtvRepository.stoppingPattern` asks `CrowdingRepository.vehicleFor` for the vehicle in Transport Victoria's GTFS
Realtime feed (read through `GtfsFeedHub`, up to 20 s old). It matches by vehicle id first, then the nearest vehicle to PTV's position or to the
timetable's expected position. That position replaces PTV's `vehiclePosition`, with its `recordedAt` taken from the
feed's timestamp, whenever the feed's is live (`LivePositionRule`: under five minutes old). PTV's position is only
the backup. When the feed's position is used, `LivePrediction` re-predicts every stop still ahead: the
vehicle's spot against the timetable gives how late it is (never early). `LiveSpeed` works out speed from two
positions (the feed sends none) and `LiveDistance` the distance to your stop, for the trip's live details card.
Crowding comes from the same feed's `occupancy_status`, `occupancy_percentage` and `multi_carriage_details`; the card
only shows when a vehicle actually reports one of them (as of November 2026, none of Transport Victoria's feeds do).

## Map panels

`MapSheet` is the floating panel for stops, lines and journeys. It has three steps (`SheetStep`): its header, open and
full page. It follows the finger through drags on its header and over-scrolls of its list, settles with
`MapSheetSettle`, and morphs its shape and colour by `rememberSheetMorph`; `NearbyPanel` uses the same morph.
`MapStopSheet` and `MapLineSheet` reuse the stop and line pages' list items (`stopDetailItems`, `routeDetailItems`).
`Navigator.openStop` and `openRoute` send stops and lines to the Map tab, and lines go through `MapLineRequests`.
`MapControlFlow` lays out the control pills left to right and wraps them into rows that stack upward.
Between open and full page `MapSheet` lays itself out as its page: a layout modifier grows it past its parent to
the screen's edges, the header folds away, the status bar's height is reserved and the list's padding moves to the
page's. Once it lands it opens the page (`StopDetailKey`, `RouteDetailKey`, `TripKey`, `NearbyKey`, or
`JourneyDetailKey` with `fromMap`) at the same scroll position, with no transition (`MapPageTransitions`).
Panels and pages share view models through `sharedAppViewModel`, so the page has nothing to reload. On a page,
`rememberPullDownToClose` goes back as soon as you pull past the top, and the panel, which starts at full height,
shrinks back down. `MapScreen` re-centres the camera on the panel's subject whenever the covered area settles.
`Navigator.openTrip` sends a departure to the Map tab through `AppContainer.openTripMap`: the trip layer draws it and
`MapTripSheet` shows `tripItems` (shared with `TripScreen`). `Navigator.openJourney` does the same for a planned
journey: `JourneyMapPanel` and `JourneyDetailScreen` both show `journeyItems` (summary, steps, then stop by stop) and
share `JourneyLiveViewModel` for live times. `MapOrigins` remembers where a trip or journey was opened from, so Back
returns to that stop or tab. On a trip the map follows the vehicle by default: `TripMapLayer` reports where it draws the
vehicle (`onVehicleMoved`) and `MapScreen` keeps it centred until the map is dragged or *Show the line* is tapped. One frame-by-frame camera in `MapScreen` moves the map with a panel: it sets
the padding (the uncovered part, capped), the subject (followed vehicle, picked stop or you) and the `MapTilt` zoom and
pitch from the panel's open progress together, so nothing catches up afterwards; lines and journeys are still fitted
once the panel rests. Snap zoom: while the map is focused (following you or a vehicle, showing a trip's line, a picked
stop), the gesture focal point is the uncovered part's centre and pinch-panning is off; a one-finger drag clears the
focus.

## Stop alerts

While a journey is tracked, `TrackingService` asks `StopAlertLogic.due` every loop whether a ride is about to end:
within 100 s (trains) or 70 s (trams and buses) of arriving, or within a set distance of the stop by the phone's
location, once per ride. The service declares the `location` foreground type for journeys so it can read the location
in the background. `StopAlertNotifier` posts a silent high-priority notification with a full-screen intent
(`StopAlertActivity`, shown over the lock screen) and vibrates only if the setting is on and the ringer isn't silent
(`StopAlertVibration`). It never plays a sound.

## In-app updates

`UpdateManager.checkOnOpen` runs from `MainActivity.onStart` when enabled, at most every four hours, and asks
`GitHubReleasesApi` for the repository's releases. `UpdateLogic.newest` compares versions semver-style (a pre-release
sorts below its release) and returns the newest release with an `.apk` asset, skipping drafts and, unless asked,
pre-releases. A new version is notified once. `UpdateSheetHost` shows the notes through `MarkdownText`; installing
downloads the APK into the cache with progress and streams it into a `PackageInstaller` session, whose result
(`InstallResultReceiver`) launches Android's confirmation. `REQUEST_INSTALL_PACKAGES` is declared, and the user grants
"install unknown apps" once.

## Essentials island provider

`island.JourneyIslandService` implements the [Essentials Island SDK](../third_party/essentials-island/ISLAND_PROVIDERS.md)
as a provider. `JourneyIsland` builds the payload (compact cells, line, expanded size) within the host's validation
limits, `IslandIcons` renders small bitmaps (including the severity-coloured alert icons), and `IslandExpanded` draws the
expanded cards. The user chooses what is shown in *Settings → Island*. The host allows few peeks, so Journey peeks
only at meaningful moments (`TrackingPeekPolicy`). `IslandHostSimulatorTest` plays the host side of the protocol.

## UI system

- **Theme:** `MaterialExpressiveTheme` with dynamic colour, an optional pitch-black dark theme and expressive
  motion. Mode colours and typography live in `ui.theme`.
- **Icons:** Material Symbols **Rounded** vectors in `res/drawable/rounded_*`, accessed through `Sym`. There are no
  fallbacks to the old icon set. `res/raw/keep.xml` stops release builds stripping them (they're loaded by name).
- **Navigation bar styles** (`BarStyle`, chosen in *Settings → Appearance*):
  - **Bottom bar (default).** One floating toolbar (`JourneyFloatingToolbar`) is drawn above the whole navigation
    stack by `AppChromeHost`. Screens don't draw it: they *register* what it should show with `RegisterChrome`
    (`ChromeSpec.Tabs` from the home screen, `ChromeSpec.Page` from `ReusableTopAppBar`), and the newest
    registration wins. A page appearing on top takes over and the tabs return when it leaves, with the bar morphing
    between the two. Pages give it a title, a back action, an optional main action (`pageFab`) and small icon actions.
  - **Top pill (classic).** `ReusableTopAppBar` draws a floating title pill at the top of each page, and the toolbar
    shows only on the three tabs. This is the original code path and is kept intact.
  - Either way content scrolls under the bars with an AGSL progressive blur (`progressiveBlur`), skipped below
    Android 13 or in power-saving mode. In the bottom bar style one `appEdgeBlur` around the whole navigation stack
    blurs the status bar area and the area behind the bar (fading out while the bar is hidden); in the top pill style
    each page uses `floatingBarBlur`.
- **Type:** `buildTypography` sets Google Sans Flex's optical size, width, weight, slant and roundness (always fully
  rounded) per role, including Material 3 Expressive's emphasized styles. The widget draws with the same font.
- **Sheets:** `StandardBottomSheet(scrollable = true)` for forms (opens full height, scrolls, lifts above the keyboard).

## Testing

| Layer | Approach |
|---|---|
| Pure logic | JUnit (fares, trip progress, ledger, profile stats, planner and API mapping, signing) |
| Network clients | OkHttp `MockWebServer` and the shared `FakePtvServer` |
| Screens and flows | Robolectric with native graphics and Compose test rules, rendering real screens to PNGs in `app/build/screenshots/` |
| Island | Payload limits (`JourneyIslandModelTest`) and a simulated host (`IslandHostSimulatorTest`) |
| Resources | `SymbolsTest` checks every symbol exists, and that release shrinking keeps them |

No test needs a device, the internet or real keys.

## Build notes

- Dependency versions are in [`gradle/libs.versions.toml`](../gradle/libs.versions.toml). `compileSdk` is 37 with minor API
  level 1 (the island SDK needs it), `minSdk` 26, and the Java toolchain is 25.
- The Essentials island SDK modules are vendored in `third_party/` and included as Gradle projects.
- Keys and signing come from `.env` (see `.env.template`), then environment variables, then the old
  `local.properties` names. `app/build.gradle.kts` turns them into `BuildConfig` fields, a resource value for the
  Mapbox token and a `release` signing config.
- Release builds use R8 and resource shrinking. They're signed with the release keystore from `.env`, or with the
  debug key when none is set. Debug builds use the `.dev` application id suffix.

## Welcome, shortcuts and backup

`WelcomeHost` (drawn over everything in `MainActivity`) shows the welcome screens when `WelcomeLogic.showWelcome`
(not done, and nothing set up yet) and "What's new" once per version after that (`WHATS_NEW_SEEN`), with GitHub's notes
for the version or built-in highlights. It's on only when `AppContainer.showWelcome` is (the real app, not tests).
`AppShortcuts` keeps the launcher's dynamic shortcuts in step with saved places and favourites (`JourneyApp`), and
`MainActivity` hands a shortcut's action to the navigator. `BackupManager` writes every preferences store to one typed
JSON file (`BackupCodec`) and restores it, leaving API keys and tokens out of the file and in place on the phone.
`LiquidRipple` runs an AGSL displacement shader over a container (Android 13+) for the myki read and trip logged moments.

## Live position stream, speed and carriages

`data.live` follows a tracked service live. `GtfsFeedHub` is the one reader of each GTFS Realtime vehicle positions
feed: reads never overlap (a read already on its way is shared), one-off readers (crowding, `PtvRepository`) take a
read up to 20 s old, and `watch(feed)` is a shared flow that learns the feed's period from its header timestamps and
asks again half a second before the next one is due, then every 1.5 s until it appears (`FeedRhythm`), so a new
position is in hand within a second or two of publication at two or three requests per cycle. `LiveVehicles.fixes`
merges that with PTV's `/v3/runs/{ref}/route_type/{type}` (small; every 12 s) into dated `LiveFix`es, passing on only
ones newer than the last (`LiveFixRules`); the feed's vehicle is matched by PTV's carriage or fleet numbers, else the
nearest to the last fix within a radius that grows with its age.

`TripMapLayer` (Aston's motion model) is fed from that stream by `LiveFixesEffect`, with each fix's age given so the
model dates it exactly when it was recorded (`motionModelAgeSeconds`). `TripViewModel.watchLive` follows the same
stream while the trip panel or page is open: `LiveSpeedEstimator` measures speed along the line through the stops,
`LiveEta.apply` predicts the stops ahead (delay at the fix's own time, the next stop refined by distance, speed and
braking, never before the timetable), and `LivePlacement` moves an old fix on by speed and the predicted times
(`LiveDeadReckoning`) for the live cards. The whole pattern refreshes every 30 s.

`CarriagePillsLayer` draws the vehicle as its `Consist` (from `ConsistResolver`: the feed's carriage numbers, PTV's
numbers or description, or the typical vehicle; Metro carriage number ranges give the fleet) along Aston's `PathModel`,
placed from the live position by `PositionAnchor` (`CarriageLayout.spans`). A `GlideFollower` (critically damped
spring with the target's speed fed forward) smooths the model's distance, and the GeoJSON source is updated about 30
times a second. Widths come from a zoom expression (exaggerated when zoomed out); round caps are inset so carriages
don't touch.

## Infrastructure and boom gates

`data.infra` reads `assets/infrastructure.json` (an OpenStreetMap extract for Victoria, ODbL; see
THIRD_PARTY_NOTICES.md) once into an `InfraIndex` (cells of 0.01°). Each item is a kind, position, name, the railway's
bearing at a crossing and flags (gates, lights, regional). The file is rebuilt with an Overpass script: level and
pedestrian crossings on active railways (their parent railway gives the bearing, their parent road the name; untagged
Metro crossings are taken as gated), railway crossings, rail and tram bridges (merged within 60 m), tunnels,
footbridges and underpasses near the railway, roads over the railway in Melbourne, and clearances under 4.3 m.

`InfrastructureLayer` hands the map only what's on screen at a useful zoom (`InfraSelection`), as icon blips drawn
from vector drawables, filtered by the mode chips; a tap shows a `ViewAnnotation` callout.

`BoomGateLogic`: a journey's walks before a service are checked for crossings within 18 m of the path
(`crossingsOnPath`); while tracking, `likelyCrossing` uses the side of the railway (from the crossing's bearing) you
and the stop are on, picking the crossing nearest the straight walk unless a footbridge or underpass is as near.
`BoomGateRepository.advise` takes departures at the nearest station ahead and behind along the railway: a run at both
passes at its share of the running time between them (`passBetween`), a run at one could be going either way. Gates
close 30 s before a train (55 s within 350 m of a station) until it has cleared plus 10 s; overlapping closures are
merged and the wait at your arrival gives how much earlier to leave. `BoomGateCard` shows it on journeys;
`TrackingService` brings *Time to leave* forward by it.

## Map stops layer

`StopDotsLayer` draws every stop from one GeoJSON source (built off the main thread when the stops change) with a
circle layer, and the picked stop with a second layer whose filter is the only thing that changes on a pick. Taps are
resolved with `queryRenderedFeatures`.

## Your places and lines

`data.places`: `PlacePriority.ordered` ranks saved places (Settings order first, then Home, Work, the rest as saved)
and leaves out ones switched off (`Prefs.PLACE_HIDDEN`). `PlaceLineFinder.links` takes a stop's departures and, for
each line and direction, the stops after this one (`PtvRepository.stopsOnRoute` for that direction, in stop-sequence
order and disk-cached; if PTV's sequences don't order them, the run's stopping pattern), and finds the places within
`Prefs.PLACE_WALK_METERS` of one of them (`PlaceReach`); direct services only, and never a place you're already near.
`PrimaryLine` (route type, route, optional direction, label) is stored in `Prefs.PRIMARY_LINES` in order.
`YourLinesCard` (top of `stopDetailItems`) shows a row per reachable place, then per primary line leaving there
(`YourLines.rows`). For You's `nearbySection` orders stops with `NearbyPlacesFirst` from the same links for stops whose
boards are loaded, showing the next departure towards the top place. Settings rows live in `PlacesSettings.kt`.

## Timeline

`data.timeline`: `TimelineTrip`s in their own DataStore (`journey_timeline`, in backups), newest first, at most 3,000.
`TimelineRecorder` runs on each turn of `TrackingService`'s loop: a tracked service is recorded 90 s after it leaves
(keeping the last departure seen, since PTV's board drops it), from the stop towards its destination; a tracked
journey's rides are recorded as each ends, if it left while tracking. `RideCheck` confirms a ride from location (at
the stop then 350 m away; or within 400 m of a ride's line part-way). `MykiTimeline` turns logged myki trips into
timeline trips at read time. `TimelineInsights` gives a day's `DayRecap`, the last 30 days and the month's `Insight`s.
Profile shows `TimelineSection` and `InsightsSection` below its stats.

## Garmin watch

A Connect IQ watch app for the Forerunner 265 lives in `garmin-app/` (Monkey C; built with the garmin-dev skill's
scripts from that folder). The phone side is `com.ssethhyy.journey.garmin`, on Garmin's Connect IQ Mobile SDK
(`ciq-companion-app-sdk`), off until Settings → *Garmin watch* is switched on.

- `GarminBridge` owns the SDK: it starts it (WIRELESS through Garmin Connect, or TETHERED to the simulator over ADB
  in debug builds with *Simulator* on), lists devices, keeps the linked device (`Prefs.GARMIN_DEVICE_ID`), sends
  messages and exposes requests from the watch. `APP_ID` must match `garmin-app/manifest.xml`'s id.
- `GarminSync` (started in `JourneyApp.onCreate`) sends a snapshot (favourites with their next departures, the
  relevant disruptions from `ForYouDisruptions` with the For You scope set to favourites, and any tracked trip) when
  the watch says hello, favourites change or a trip starts, and track updates every 30 s or when they change.
  Starting a trip opens the app on the watch if *Open on the watch* is on. `GarminSyncWorker` refreshes every 15 min.
- `TrackingManager.detail` carries what the watch needs from the tracking loop (distance, leave-by time, walk
  minutes, alerts such as "leave now").
- `GarminPayload` builds the messages: short keys, absolute epoch times and journey steps, so the watch can keep
  counting down, work out the phase and the pace (`Store.pace` mirrors `PaceLogic`) with the phone away. It strips
  HTML and characters the watch fonts lack.

On the watch, `Background.mc` receives messages while the app is closed and writes them to `Application.Storage`
(`Store.mc`), which the app, its glance (`Glance.mc`) and every screen read. `HomeView` and the other lists use
`FrList`, drawn to the 265's own menu metrics (100 px rows, focus in the middle band, `FONT_TINY`/`FONT_XTINY` with Roboto Italic when focused, from the device's layout file); `Ui.highlight` recreates the native slanted focus highlight with gradients into a cached `BufferedBitmap` per colour; `TrackView`'s first page copies the PacePro screen (`Ui.pacePill`, `Ui.paceBar`, `Ui.divider`; positions measured on the 416 px display), its pages switch with `switchToView` slides, and `FrList` eases its rows (`_shift`) and follows `onDrag`. The glance's closest favourite is `Near.mc`: the newer of `Position.getInfo()` (last known, no GPS) and the phone's `me` location, compared with each favourite's `la`/`lo` (1e-5 degrees), cached in Storage for 5 minutes and filtered by the `glanceSkip` mode bits. Debug builds have Settings →
*Load demo data* for the simulator.
