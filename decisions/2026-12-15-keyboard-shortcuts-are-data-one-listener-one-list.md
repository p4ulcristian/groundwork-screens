# Keyboard shortcuts are data: one listener, one list, a fifth start

> Replaced by [The keys go to groundwork-controls](2026-12-15-the-keys-go-to-groundwork-controls.md) (v0.10.3).

> The user's decision, 2026-12-15 (Iron Rainbow #2629: "a keyboard shortcuts module: shortcuts declared in one place, listed"). Since v0.10.2.

**What was wrong:** an app on groundwork-screens had no place for keyboard shortcuts. Iron Rainbow grew seventeen `keydown` listeners on the window, each in its own component; nothing listed them, two could take the same keys without anyone noticing, and the customizer's hand-written list of shortcuts advertised keys no code handled.

**Decision:** a fifth start, `:groundwork-screens/start-keys`, with its own settings (settings/keys-settings-shape):

- `:shortcuts`: every shortcut, each a map with every key written out: `:id`, `:keys` (text, `"Mod+K"`, `"?"`, `"ArrowLeft"`; Mod is Cmd on a Mac, Ctrl elsewhere), `:event` or `:hold` (the other nil), `:where` (`:everywhere`, an area: the namespace of the page names, or a set of page names), `:group` and `:text` (text keys).
- `:platform`: `:mac` or `:other`; `groundwork-screens.api/find-platform` reads the browser's.
- The start checks them together and refuses, as any bad setting: keys that are no keys, one id twice, an event and a hold both or neither, a key the browser keeps (`Mod+W`, `Mod+T`, …), two shortcuts on the same keys that can work on one page.
- One listener on the window. A press dispatches its shortcut's event once (a held key doesn't repeat it) and prevents the browser's own action. A `:hold` is dispatched with `true` on the way down and `false` on the way up, or when the window loses focus while it is held. While a key goes into a field, only a shortcut with Mod or Alt runs.
- What lists shortcuts reads the same list: `[:groundwork-screens/keys-of-page]` (the page's shortcuts, each with `:shown`, `"⌘K"` or `"Ctrl+K"`) and `[:groundwork-screens/keys-of id]` (one shortcut's keys as shown, nil where it doesn't work). `show-keys` shows any keys for a platform. How the list looks is the app's.

**Why:** a shortcut needs what groundwork-screens already has: the page shown (where it works) and its texts (what it says). One list means the keys that run and the keys that are listed can't differ, and a clash is found at the start, not by a person pressing the keys.

**Instead of:**
- **a library of its own:** it would be handed the page shown by groundwork-screens anyway; a dependency in disguise, and one more repo to tag
- **each app its own registry:** the next app writes it again
- **a component claiming a shortcut while it is drawn:** then the list is no longer one place; an app sends the key to whatever is open through one event instead
- **a person's own keys now:** nobody asked yet; an app that wants them adds an event that swaps the keys, checked the same way
- **Escape and a field's own keys in the list:** closing what is open and moving in a dropdown are how a component behaves, not shortcuts
