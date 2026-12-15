(ns groundwork-screens.keys-test
  "Keyboard shortcuts as data (groundwork-screens.keys): the keys read and shown, where
   a shortcut works, the problems refused at the start, and a press, a
   hold and a field through the events the window's listener dispatches."
  (:require
   [cljs.test :refer [async deftest is testing]]
   [groundwork-screens.api :as screens]
   [groundwork-screens.keys :as shortcuts]
   [re-frame.core :as rf]
   [re-frame.db :as rf-db]))

(rf/set-loggers! {:warn (fn [& args]
                          (when-not (some #(and (string? %) (.includes % "outside of a reactive context")) args)
                            (apply js/console.warn args)))})

(def ^:private heard (atom []))

(rf/reg-event-db :keys-test/heard (fn [db [_ & more]] (swap! heard conj (vec more)) db))

(defn- shortcut [id keys where & {:keys [hold]}]
  {:id id :keys keys :event (when-not hold [:keys-test/heard id]) :hold (when hold [:keys-test/heard id])
   :where where :group :shortcuts/general :text (keyword "shortcuts" (name id))})

(def ^:private any-store
  {:watch! (fn [_ _] (fn [])) :ask-again! (fn [_]) :changed! (fn [_]) :asking? (fn [_] false) :kept-answer (fn [_] nil)})

(defn- thrown-data [f]
  (try (f) nil (catch :default e (ex-data e))))

(defn- start!
  "A fresh db, the answers and the keys started, on a page named page-name (nil: none)."
  [shortcuts-list page-name platform]
  (reset! rf-db/app-db {})
  (reset! heard [])
  (rf/dispatch-sync [:groundwork-screens/start-answers {:store any-store :send-write! identity
                                                        :retry-writes {:times 0 :wait-ms 0} :shaper :a-shaper
                                                        :on-answer-failed nil :on-signed-out nil :signed-out-reason nil}])
  (rf/dispatch-sync [:groundwork-screens/start-keys {:shortcuts shortcuts-list :platform platform}])
  (swap! rf-db/app-db assoc-in [:groundwork-screens :page] (when page-name {:name page-name})))

(defn- after-ms [ms f] (js/setTimeout f ms))

(defn- steps
  "Each step, then re-frame's queue run, then the next: a shortcut's
   event is dispatched, not run inside the key's."
  [done & fs]
  (if-let [[f & more] (seq fs)]
    (do (f) (after-ms 10 #(apply steps done more)))
    (done)))

(defn- press! [keys-text typing?]
  (rf/dispatch-sync [:groundwork-screens/-key-down (shortcuts/parse-keys keys-text) typing? nil]))

(deftest keys-are-read-from-text
  (is (= {:mod true :shift true :alt false :key "k"} (shortcuts/parse-keys "Mod+Shift+K")))
  (is (= {:mod false :shift false :alt false :key "f"} (shortcuts/parse-keys "F")))
  (is (= {:mod false :shift false :alt false :key "arrowleft"} (shortcuts/parse-keys "ArrowLeft")))
  (testing "a symbol is the character typed: its Shift is not compared"
    (is (= {:mod false :shift nil :alt false :key "?"} (shortcuts/parse-keys "?"))))
  (testing "text that is no keys"
    (is (nil? (shortcuts/parse-keys "Hyper+K")) "an unknown modifier")
    (is (nil? (shortcuts/parse-keys "Mod+")) "no key")
    (is (nil? (shortcuts/parse-keys "Mod+Mod+K")) "a modifier twice")))

(deftest keys-are-shown-as-the-keyboard-shows-them
  (is (= "⌘K" (screens/show-keys "Mod+K" :mac)))
  (is (= "Ctrl+K" (screens/show-keys "Mod+K" :other)))
  (is (= "⇧⌘K" (screens/show-keys "Mod+Shift+K" :mac)))
  (is (= "Ctrl+Shift+K" (screens/show-keys "Mod+Shift+K" :other)))
  (is (= "⇧P" (screens/show-keys "Shift+P" :mac)))
  (is (= "?" (screens/show-keys "?" :other)))
  (is (= "←" (screens/show-keys "ArrowLeft" :mac)))
  (is (= "Esc" (screens/show-keys "Escape" :other))))

(deftest a-shortcut-works-where-it-says
  (let [everywhere (shortcut :app/list "?" :everywhere)
        flex       (shortcut :flex/search "Mod+S" :flex)
        two-pages  (shortcut :labs/fullscreen "F" #{:labs/looks-editor :labs/looks-editor-id})]
    (is (shortcuts/applies? everywhere :flex/orders))
    (is (shortcuts/applies? everywhere nil) "everywhere works with no page too")
    (is (shortcuts/applies? flex :flex/orders) "an area: the namespace of the page's name")
    (is (not (shortcuts/applies? flex :labs/looks)))
    (is (not (shortcuts/applies? flex nil)))
    (is (shortcuts/applies? two-pages :labs/looks-editor))
    (is (not (shortcuts/applies? two-pages :labs/looks)))))

(deftest problems-are-refused-at-the-start
  (testing "fine together: one key in two areas that never meet"
    (is (nil? (shortcuts/find-key-problems [(shortcut :flex/search "Mod+S" :flex)
                                            (shortcut :labs/save "Mod+S" :labs)]))))
  (let [problems (shortcuts/find-key-problems
                  [(shortcut :app/list "?" :everywhere)
                   (shortcut :flex/list "?" :flex)                                   ; clashes with :everywhere
                   (shortcut :flex/search "Mod+S" :flex)
                   (shortcut :flex/save "Mod+S" #{:flex/orders})                     ; clashes: a Flex page
                   (shortcut :flex/close "Mod+W" :flex)                              ; the browser's
                   (shortcut :flex/weird "Hyper+Q" :flex)                            ; no keys
                   (shortcut :flex/search "Mod+J" :flex)                             ; the id again
                   (assoc (shortcut :flex/both "Mod+B" :flex) :hold [:keys-test/heard])])] ; an event and a hold
    (is (= #{:clashes :browsers-own :keys :id :event} (set (keys problems))))
    (is (= 2 (count (:clashes problems))))
    (is (some #(.includes % ":app/list and :flex/list") (:clashes problems)))
    (is (some #(.includes % ":flex/search and :flex/save") (:clashes problems))))
  (testing "the start refuses them, as it refuses any bad setting"
    (let [{:keys [type errors]} (thrown-data #(start! [(shortcut :a/one "?" :everywhere) (shortcut :a/two "?" :a)] nil :mac))]
      (is (= :groundwork-screens/bad-settings type))
      (is (contains? (:shortcuts errors) :clashes))))
  (testing "every key required, the platform too"
    (reset! rf-db/app-db {})
    (rf/dispatch-sync [:groundwork-screens/start-answers {:store any-store :send-write! identity
                                                          :retry-writes {:times 0 :wait-ms 0} :shaper :a-shaper
                                                          :on-answer-failed nil :on-signed-out nil :signed-out-reason nil}])
    (let [{:keys [type errors]} (thrown-data #(rf/dispatch-sync [:groundwork-screens/start-keys {:shortcuts []}]))]
      (is (= :groundwork-screens/bad-settings type))
      (is (contains? errors :platform))))
  (testing "the answers start first"
    (reset! rf-db/app-db {})
    (is (= :groundwork-screens/not-started
           (:type (thrown-data #(rf/dispatch-sync [:groundwork-screens/start-keys {:shortcuts [] :platform :mac}])))))))

(deftest a-press-dispatches-its-event-on-its-pages
  (async done
    (steps done
           (fn []
             (start! [(shortcut :app/list "?" :everywhere)
                      (shortcut :flex/search "Mod+S" :flex)
                      (shortcut :labs/fullscreen "F" #{:labs/looks-editor})]
                     :flex/orders :mac)
             (press! "Mod+S" false)
             (press! "?" false)
             (press! "F" false))
           (fn []
             (is (= [[:flex/search] [:app/list]] @heard) "F is Labs' own: nothing on a Flex page")
             (reset! heard [])
             ;; while typing in a field only Mod or Alt shortcuts run
             (press! "?" true)
             (press! "Mod+S" true))
           (fn []
             (is (= [[:flex/search]] @heard) "while typing, only the Mod shortcut")
             (reset! heard [])
             (swap! rf-db/app-db assoc-in [:groundwork-screens :page] {:name :labs/looks-editor})
             (press! "Mod+S" false)
             (press! "F" false))
           (fn []
             (is (= [[:labs/fullscreen]] @heard) "another page, another set")))))

(deftest a-hold-is-told-down-and-up
  (async done
    (steps done
           (fn []
             (start! [(shortcut :labs.scene/rotate "W" #{:labs/models} :hold true)] :labs/models :other)
             (press! "W" false))
           (fn []
             (is (= [[:labs.scene/rotate true]] @heard))
             (rf/dispatch-sync [:groundwork-screens/-key-up "w"]))
           (fn []
             (is (= [[:labs.scene/rotate true] [:labs.scene/rotate false]] @heard))
             (reset! heard [])
             (press! "W" false)
             (rf/dispatch-sync [:groundwork-screens/-let-go-of-keys])
             (rf/dispatch-sync [:groundwork-screens/-key-up "w"]))
           (fn []
             (is (= [[:labs.scene/rotate true] [:labs.scene/rotate false]] @heard)
                 "a held key is let go when the window loses focus, once")))))

(deftest the-lists-read-the-same-shortcuts
  (start! [(shortcut :app/list "?" :everywhere)
           (shortcut :flex/search "Mod+S" :flex)
           (shortcut :labs/fullscreen "F" #{:labs/looks-editor})]
          :flex/orders :mac)
  (is (= [[:app/list "?"] [:flex/search "⌘S"]]
         (map (juxt :id :shown) @(rf/subscribe [:groundwork-screens/keys-of-page])))
      "the page's shortcuts, in their order, shown for the platform")
  (is (= "⌘S" @(rf/subscribe [:groundwork-screens/keys-of :flex/search])) "a hint beside a button")
  (is (nil? @(rf/subscribe [:groundwork-screens/keys-of :labs/fullscreen])) "nothing where it doesn't work"))
