# Task Context: Settings and UI

## Start here
- Model/persistence: `shared/src/main/kotlin/io/github/aeradawn/riptide/Settings.kt`
- Main settings UI: `shared/src/main/kotlin/io/github/aeradawn/riptide/ui/SettingsScreen.kt`
- Settings sections: `shared/src/main/kotlin/io/github/aeradawn/riptide/ui/SettingsSections.kt`

## Inspect for a task
Trace setting model defaults, JSON serialization/backwards compatibility, platform preference storage, draft/preview/commit flow, UI state and dependent settings.

## Regression checklist
- Existing user settings load with no data loss.
- New defaults work for existing installations.
- Immediate save and undo/revert semantics are clear and reliable.
- Platform-specific settings remain guarded appropriately.
- Menus, dropdown direction, expandable descriptions and submenus work on Android and Windows.
- Anime-only options are conditional and do not leak into non-anime behavior.

## Guardrails
Settings schema changes may affect persisted user data. Preserve serialization compatibility and test migration/default behavior. Avoid mixing UI reorganization with unrelated settings logic changes.
