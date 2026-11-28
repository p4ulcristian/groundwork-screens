# The store is five functions any server hands in

> The user's decision, 2026-11-28 (Groundwork's front end for more apps than Iron Rainbow: Claudia first). Since v0.9.0.

**What was wrong:** groundwork-screens required groundwork-live-updates and called its question store directly, in four places of `answers.cljs`. Everything else (the routes, the texts, the pages, the views) works over any server, but this one tie meant a screen could only be shown over a JVM server on Postgres. Claudia (Node runners on SQLite, talking websocket frames to many servers) could not use it.

**Decision:** `:store` in the start's settings is five functions (`settings/store-shape`), not groundwork-live-updates's store:

- `:watch!` `(fn [question on-answer]) -> stop`: tells the kept answer at once, inside the call, then each fresh one;
- `:ask-again!` `(fn [question])`;
- `:changed!` `(fn [tables])`: a set of tables a write changed, or `:any`;
- `:asking?` `(fn [question])`;
- `:kept-answer` `(fn [question])`.

groundwork-live-updates is now a test dependency only (`groundwork-screens.live-store` wraps it for the tests). groundwork's browser start wraps the store it makes the same way, so an app on groundwork changes nothing.

**Why:** the store is the one place where screens meets a server; everything a screen needs from it fits in five calls. A map of functions is plain data (malli checks it); a protocol would make every store depend on this library.

**Instead of:**
- **keeping live-updates and adding a second kind of store beside it:** two ways in, and the require stays
- **a protocol:** each app's store would need groundwork-screens to implement it, for what five functions say
- **moving the wrapper into groundwork-live-updates:** live-updates would then know about screens, one layer up
