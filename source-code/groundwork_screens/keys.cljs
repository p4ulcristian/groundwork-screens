(ns groundwork-screens.keys
  "Keyboard shortcuts as data. The app declares every shortcut once, at
   :groundwork-screens/start-keys (settings/shortcut-shape); groundwork-screens keeps
   one listener on the window, finds the shortcut for the keys pressed on
   the page shown, and dispatches its event. What lists them, a sheet of
   the page's shortcuts or a hint beside a button, reads the same list,
   [:groundwork-screens/keys-of-page] and [:groundwork-screens/keys-of id], so it
   shows only what runs.

   Keys are written as text: modifiers, then the key, joined by +:
   \"Mod+K\", \"Shift+P\", \"?\", \"ArrowLeft\", \"F\". Mod is Cmd on a
   Mac and Ctrl elsewhere, one declaration for both. A letter is matched
   whatever its case; a symbol (? / [) is the character typed, so the Shift
   that makes it is not written and not compared. While a key goes into a
   field (an input, a textarea, a select, an editable element), only a
   shortcut with Mod or Alt runs: a plain ? or F is text there.

   A shortcut is an :event, dispatched once per press (a key held down
   doesn't repeat it), or a :hold, dispatched with true when the key goes
   down and false when it comes up, or when the window loses focus while
   it is held (the 3D tools' hold-to-switch)."
  (:require
   [clojure.string :as str]
   [re-frame.core :as rf]))

;; ─── keys as data ────────────────────────────────────────────────────────────

(def ^:private modifier-names {"mod" :mod "shift" :shift "alt" :alt})

(defn- symbol-key?
  "One character that is no letter and no digit: ? / [ . The character
   typed already says whether Shift was down."
  [k]
  (and (= 1 (count k)) (not (re-matches #"[a-z0-9]" k))))

(defn parse-keys
  "\"Mod+Shift+K\" -> {:mod true :shift true :alt false :key \"k\"}, nil
   for text that is no keys (an unknown modifier, no key). A symbol's
   :shift is nil: it is not compared."
  [text]
  (let [parts (str/split (str text) #"\+" -1)
        key   (str/lower-case (last parts))
        mods  (map str/lower-case (butlast parts))]
    (when (and (seq key) (every? modifier-names mods) (= (count mods) (count (distinct mods))))
      (let [held (set (map modifier-names mods))]
        {:mod   (contains? held :mod)
         :shift (if (symbol-key? key) nil (contains? held :shift))
         :alt   (contains? held :alt)
         :key   key}))))

(defn- typed-key
  "The key of a keydown, lower case. With Alt down a Mac types another
   character (Alt+P is π): the physical letter or digit is read then."
  [^js e]
  (let [code (str (.-code e))]
    (if (and (.-altKey e) (re-matches #"(Key[A-Z]|Digit[0-9])" code))
      (str/lower-case (subs code (dec (count code))))
      (str/lower-case (str (.-key e))))))

(defn pressed
  "A keydown or keyup as parse-keys gives keys, on this platform: Mod is
   the Cmd key on :mac, Ctrl on :other."
  [^js e platform]
  (let [key (typed-key e)]
    {:mod   (boolean (if (= :mac platform) (.-metaKey e) (.-ctrlKey e)))
     :shift (if (symbol-key? key) nil (boolean (.-shiftKey e)))
     :alt   (boolean (.-altKey e))
     :key   key}))

(defn typing?
  "Does the key go into a field? The element it is typed into, the first
   of the event's path: a field inside a shadow root retargets the event
   to its host."
  [^js e]
  (let [^js el (or (some-> (.-composedPath e) (.call e) (aget 0)) (.-target e))
        tag    (some-> el .-tagName str/lower-case)]
    (boolean (or (contains? #{"input" "textarea" "select"} tag)
                 (some-> el .-isContentEditable true?)))))

;; ─── where a shortcut works ──────────────────────────────────────────────────

(defn applies?
  "Does the shortcut work on the page named page-name (nil: no page)?
   :where is :everywhere, an area (a simple keyword: the namespace of the
   page names, :flex for :flex/orders) or a set of page names."
  [{:keys [where]} page-name]
  (cond
    (= :everywhere where) true
    (nil? page-name)      false
    (set? where)          (contains? where page-name)
    :else                 (= (name where) (namespace page-name))))

(defn- areas-meet?
  "Can two :where work on one page?"
  [a b]
  (cond
    (or (= :everywhere a) (= :everywhere b)) true
    (and (set? a) (set? b))                  (boolean (some a b))
    (set? a)                                 (boolean (some #(= (name b) (namespace %)) a))
    (set? b)                                 (recur b a)
    :else                                    (= a b)))

(def browsers-own
  "Keys a page can't take: the browser or the system keeps them however
   the page asks."
  #{"Mod+W" "Mod+T" "Mod+N" "Mod+Q" "Mod+Shift+T" "Mod+Shift+N" "Mod+Shift+W"})

(defn find-key-problems
  "Problems with the shortcuts, by kind, nil for none: keys that are no
   keys, one id twice, an event and a hold both or neither, a key the
   browser keeps, two shortcuts on the same keys that can work on one
   page."
  [shortcuts]
  (let [parsed   (map (fn [s] [s (parse-keys (:keys s))]) shortcuts)
        bad-keys (for [[s p] parsed :when (nil? p)] (str (:id s) ": \"" (:keys s) "\" is no keys"))
        twice    (for [[id n] (frequencies (map :id shortcuts)) :when (< 1 n)] (str id " is declared " n " times"))
        one-act  (for [s shortcuts :when (= (nil? (:event s)) (nil? (:hold s)))]
                   (str (:id s) ": an :event or a :hold, one of them, the other nil"))
        owned    (set (keep parse-keys browsers-own))
        taken    (for [[s p] parsed :when (and p (contains? owned p))] (str (:id s) ": the browser keeps " (:keys s)))
        clashes  (for [[i [a pa]] (map-indexed vector parsed)
                       [b pb]     (drop (inc i) parsed)
                       :when (and pa (= pa pb) (areas-meet? (:where a) (:where b)))]
                   (str (:id a) " and " (:id b) " are both " (:keys a) " where both work"))
        problems (cond-> {}
                   (seq bad-keys) (assoc :keys (vec bad-keys))
                   (seq twice)    (assoc :id (vec twice))
                   (seq one-act)  (assoc :event (vec one-act))
                   (seq taken)    (assoc :browsers-own (vec taken))
                   (seq clashes)  (assoc :clashes (vec clashes)))]
    (not-empty problems)))

(defn find-shortcut
  "The shortcut for these pressed keys on the page named page-name, or
   nil. While typing in a field, only one with Mod or Alt."
  [shortcuts page-name keys typing?]
  (when-not (and typing? (not (:mod keys)) (not (:alt keys)))
    (some #(when (and (applies? % page-name) (= keys (parse-keys (:keys %)))) %) shortcuts)))

;; ─── keys as people read them ────────────────────────────────────────────────

(def ^:private named-keys
  {"arrowleft" "←" "arrowright" "→" "arrowup" "↑" "arrowdown" "↓"
   "escape" "Esc" "enter" "Enter" " " "Space" "space" "Space" "tab" "Tab"
   "backspace" "Backspace" "delete" "Delete"})

(defn- show-key [k]
  (or (named-keys k) (if (= 1 (count k)) (str/upper-case k) (str (str/upper-case (subs k 0 1)) (subs k 1)))))

(defn show-keys
  "The keys as the person's keyboard shows them: \"Mod+Shift+K\" is
   \"⌘⇧K\" on :mac and \"Ctrl+Shift+K\" on :other; \"ArrowLeft\" is
   \"←\"."
  [text platform]
  (let [{:keys [mod shift alt key]} (parse-keys text)
        key (show-key key)]
    (if (= :mac platform)
      (str (when alt "⌥") (when shift "⇧") (when mod "⌘") key)
      (str/join "+" (cond-> [] mod (conj "Ctrl") alt (conj "Alt") shift (conj "Shift") true (conj key))))))

(defn find-platform
  "The platform the browser runs on, for :platform: :mac on a Mac, an
   iPhone or an iPad, :other elsewhere."
  []
  (let [agent-data (some-> js/navigator .-userAgentData .-platform)
        platform   (or agent-data (.-platform js/navigator) "")]
    (if (re-find #"(?i)mac|iphone|ipad" platform) :mac :other)))

;; ─── the start, the listener, the events ─────────────────────────────────────

(defn start-keys
  "The keys part of a started groundwork-screens: the shortcuts and the
   platform, nothing held."
  [screens]
  (assoc screens :keys-held {}))

(defonce ^:private listening (atom nil))

(defn- stop-listening! []
  (when-let [{:keys [down up blur]} @listening]
    (js/window.removeEventListener "keydown" down)
    (js/window.removeEventListener "keyup" up)
    (js/window.removeEventListener "blur" blur)
    (reset! listening nil)))

(defn start-listening!
  "One listener for the window, the one before it let go (a second start,
   a hot reload). dispatch-sync, so a shortcut found prevents the
   browser's own action before the listener returns."
  [platform]
  (when (exists? js/window)
    (stop-listening!)
    (let [down (fn [^js e]
                 (when-not (.-repeat e)
                   (rf/dispatch-sync [:groundwork-screens/-key-down (pressed e platform) (typing? e) e])))
          up   (fn [^js e] (rf/dispatch-sync [:groundwork-screens/-key-up (typed-key e)]))
          blur (fn [_] (rf/dispatch-sync [:groundwork-screens/-let-go-of-keys]))]
      (js/window.addEventListener "keydown" down)
      (js/window.addEventListener "keyup" up)
      (js/window.addEventListener "blur" blur)
      (reset! listening {:down down :up up :blur blur}))))

(rf/reg-fx :groundwork-screens/-listen-to-keys (fn [platform] (start-listening! platform)))

(rf/reg-fx :groundwork-screens/-prevent-default (fn [^js e] (when e (.preventDefault e))))

(rf/reg-event-fx :groundwork-screens/-key-down
                 (fn [{:keys [db]} [_ keys typing? e]]
                   (let [screens (:groundwork-screens db)]
                     (when-let [{:keys [id event hold]} (find-shortcut (get-in screens [:started :shortcuts])
                                                                       (get-in screens [:page :name])
                                                                       keys typing?)]
                       (if hold
                         {:db (assoc-in db [:groundwork-screens :keys-held id] {:key (:key keys) :hold hold})
                          :fx [[:groundwork-screens/-prevent-default e] [:dispatch (conj hold true)]]}
                         {:fx [[:groundwork-screens/-prevent-default e] [:dispatch event]]})))))

(defn- let-go
  "db with the holds that pass let-go? let go, and their events."
  [db let-go?]
  (let [held  (get-in db [:groundwork-screens :keys-held])
        going (filter (comp let-go? val) held)]
    {:db (update-in db [:groundwork-screens :keys-held] #(apply dissoc % (map key going)))
     :fx (vec (for [[_ {:keys [hold]}] going] [:dispatch (conj hold false)]))}))

(rf/reg-event-fx :groundwork-screens/-key-up
                 (fn [{:keys [db]} [_ key]]
                   (let-go db #(= key (:key %)))))

(rf/reg-event-fx :groundwork-screens/-let-go-of-keys
                 (fn [{:keys [db]} _]
                   (let-go db (constantly true))))

(defn- shown [shortcut platform]
  (assoc shortcut :shown (show-keys (:keys shortcut) platform)))

(rf/reg-sub :groundwork-screens/keys-of-page
            (fn [db _]
              (let [{:keys [started page]} (:groundwork-screens db)]
                (into [] (comp (filter #(applies? % (:name page))) (map #(shown % (:platform started))))
                      (:shortcuts started)))))

(rf/reg-sub :groundwork-screens/keys-of
            (fn [db [_ id]]
              (let [{:keys [started page]} (:groundwork-screens db)]
                (some #(when (and (= id (:id %)) (applies? % (:name page))) (:shown (shown % (:platform started))))
                      (:shortcuts started)))))
