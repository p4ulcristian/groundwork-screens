# Four starts, each its own settings

> The user's decision, 2026-11-30 (an app starts only the parts it uses; Claudia uses only the answers). Since v0.10.0. Replaces the one :groundwork-screens/start; the user chose a clean break: no old start kept beside the new ones.

**What was wrong:** one start switched on everything at once, checking every setting: the answers, "can I?", the texts and the address bar. An app with one page and its own URLs (Claudia) had to hand over pages, languages and placeholders it doesn't have, and the address bar would start following its URLs.

**Decision:** four starts, each with its own settings (settings/answers-, can-i-, texts- and pages-settings-shape):

- `:groundwork-screens/start-answers` first, always: the store and the sends;
- `:groundwork-screens/start-can-i`: the actions question;
- `:groundwork-screens/start-texts`: the languages;
- `:groundwork-screens/start-pages`: the pages and the address bar.

Each after the first throws `:groundwork-screens/not-started` when the answers haven't started. groundwork's browser start dispatches all four; an app on groundwork changes nothing. An app that starts screens itself (a test helper) dispatches the ones it needs.

**Why:** the parts don't need each other beyond the answers; starting them apart lets any app use the answers layer without the rest.

**Instead of:**
- **keeping the old start beside the new ones:** two ways to start, and the old one would keep the wall of settings
- **optional settings with defaults:** groundwork's settings are all required; four small starts keep that
