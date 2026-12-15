# The keys go to groundwork-controls; groundwork-screens keeps find-page

> The user's decision, 2026-12-15 (Iron Rainbow #2629, the same day). Since v0.10.3. Replaces [Keyboard shortcuts are data: one listener, one list, a fifth start](2026-12-15-keyboard-shortcuts-are-data-one-listener-one-list.md).

**What changed:** the keyboard shortcuts went into groundwork-screens as a fifth start (v0.10.2). Within the day the user asked for gamepads too, Xbox and PlayStation, and for the highlight to be moved by the arrows and the d-pad, in every app: some 800 lines about input, of which screens' part is only telling which page is shown.

**Decision:** the keys part leaves groundwork-screens for its own library, [groundwork-controls](https://github.com/p4ulcristian/groundwork-controls) (keyboard and gamepads, one list, navigation by position). `:groundwork-screens/start-keys`, its settings and subscriptions are gone; nothing used them (groundwork v8.5.0 started them with the apps' empty lists). groundwork-screens gains `find-page`: the page shown, read from a db, which groundwork hands groundwork-controls as `:find-page-name`.

**Why:** groundwork-screens is the screens over the question store; input is another job. One function from a db keeps the two apart, as the store's five functions keep screens apart from the server.

**Instead of:**
- **keeping the keys here and adding pads:** screens would be the keyboard's and the pads' library too
- **groundwork-controls requiring groundwork-screens for the page:** a library would need screens to know where it is; a function handed in needs nothing
