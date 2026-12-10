# Changelog

## 1.5.3

- Gesture passthrough now covers every overlay window (bar, arrows, badges, detail cards, swipe lines, picker layer), not just the bar, so script taps land on the app underneath even where the overlay sits.
- The controller stays fully interactive while running: buttons and dragging still work, with a distinct running color.
- Position is now locked strictly to the user's drop point;形态切换 and content changes never move it.
- Long-press duration is independent and no longer overwritten by the generic hold setting.
- Redesigned the quick-settings panel: global rhythm cards plus separate action defaults for tap, long press and swipe.
- Added configurable default long-press and swipe durations for new points.


## 1.5.2

- Fixed: editing a point no longer crashes the overlay service (the dialog now uses a themed context with an exception guard).
- Fixed: the script could not start because the overlay service crashed on edit; startup works again.
- Fixed: the first swipe point's end handle could not be dragged (tag sentinel collision); replaced with explicit drag targets.
- Fixed: the floating bar no longer shifts on every action; its position is now locked to where the user dropped it.
- Fixed passthrough switching to be exception-safe so it cannot abort gesture injection.
- Changed the delete-last-point icon to a minus sign to match the add button and distinguish it from clear-all.


## 1.5.1

- Restored the brand-orange color for point markers and number badges.
- The floating bar now stays where you drop it; adding points, picking, folding, and settings no longer move it. Only a manual drag release snaps to an edge.
- Editing a point now opens a dialog on the overlay layer instead of jumping back to the app.
- Tapping a saved profile switches to it directly without the unsaved-changes prompt.
- Moved the settings button to the bottom of the expanded button group.
- Fixed swipe drag: the end point now uses its own coordinates as the drag base, dragging no longer rebuilds marker windows, and the dashed line shares the same coordinate system as the markers.
- Script gestures now pass through the floating window to the app underneath; the script never moves or collapses the overlay.


## 1.5.0

- Added per-point action types: tap, long press (600 ms), and swipe (400 ms with editable start/end points).
- Replaced circular markers with four-arrow crosshairs; the number badge now expands/collapses point details.
- Added point marker dragging, saved profiles compatibility, and a hide/show markers button.
- Point details and editing are disabled while tapping is running or paused.
- The floating controller now stays where you drop it and only snaps near a screen edge.

## 1.4.0 (AutoTapper1)

- Renamed the package to `com.yinhush.autotapper1` so the app installs alongside the original.
- Switched to a fixed signing key so new builds install over the previous version.
- Redesigned the floating controller as a draggable vertical bar with a fold button for the settings, profiles, and save-profile buttons.
- Added Saved profiles and Save profile buttons to the floating bar for loading and saving whole setups.
- Added a status capsule beside the ball or bar while tapping, with tap-to-expand details.
- Removed the automatic update check on launch and update notifications; updates are checked only from the Check for updates button, against yin-hush/AutoTapper1.

## 1.3.0

- Added System, Light, and Night themes with theme-aware app and overlay icons.
- Added an in-app language selector for System, Simplified Chinese, and English.
- Added edge snapping and right-edge default placement for the floating controller.
- Simplified opening behavior: the main button opens the controller without starting point capture.
- Added separate delete-last and stop/clear-all controls; after stopping, the same button clears all points with one tap.
- The controller now collapses automatically when tapping starts and reuses persistent windows for collapse, expand, and point-picking transitions.
- Removed routine success Toasts during normal controller operations; validation and permission errors still appear.
- Replaced overlay text controls with compact icon buttons and fixed picker-button overflow.
- Permission rows now disappear when access is granted and return only when access is lost.
- Added a concise text-only tutorial from the top-right help button.
- Expanded every numeric click-setting hint with its valid range and the effect of higher or lower values.

## 1.2.0

- Redesigned the app and floating controller around the night-sky orange brand system.
- Added true pause and resume while preserving point, repeat, and round progress.
- Added named profiles for saving, updating, switching, and deleting complete setups.
- Added per-point delay, consecutive tap count, and press duration settings.
- Added unsaved-profile protection and explicit pending states for long-press pause/stop.
- Restricted dynamic control broadcasts to this application.

## 1.1.1

- Redesigned the main screen and floating controller.
- Added controller opacity controls and large-screen layouts.
- Added animated point removal and refreshed visual assets.

## 1.1.0

- Added release update checks and update notifications.
- Added version information and a manual update check.

## 1.0.0

- Added ordered multi-point tapping with finite or infinite rounds.
- Added a draggable floating controller and point list management.
- Added migration from the previous single-point configuration.
