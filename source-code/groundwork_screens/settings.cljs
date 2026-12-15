(ns groundwork-screens.settings
  "groundwork-screens's start settings, as a malli shape, checked before anything
   starts. Nothing has a default: every key is written out, nil where
   nothing applies, and a missing or unknown one refuses, named, with every
   other problem at once (:groundwork-screens/bad-settings). They are values the app
   hands in, not data crossing an edge, so malli checks them itself."
  (:require
   [groundwork-languages.api :as languages]
   [groundwork-screens.keys :as shortcuts]
   [malli.core :as malli]
   [malli.error :as malli-error]))

(def question-shape
  "A question, as groundwork-live-updates keeps it: [name params]."
  [:tuple :qualified-keyword :any])

(def event-shape
  "A re-frame event: a vector whose first value is the event's keyword."
  [:and vector? [:fn {:error/message "should be a re-frame event, [:its/name …]"} #(keyword? (first %))]])

(def store-shape
  "The question store, as five functions, so any server fits (groundwork's: groundwork-live-updates's
   store; another app's: its own line to its server):
   :watch!       (fn [question on-answer]) -> stop: tells the kept answer at once, inside the call,
                 when there is one, then each fresh answer, until stop is called;
   :ask-again!   (fn [question]): asks it afresh now;
   :changed!     (fn [tables]): a write changed these tables (a set, or :any for everything): every
                 watched question that read one is asked again;
   :asking?      (fn [question]) -> whether an answer is on its way;
   :kept-answer  (fn [question]) -> the answer kept now, or nil."
  [:map {:closed true}
   [:watch! fn?] [:ask-again! fn?] [:changed! fn?] [:asking? fn?] [:kept-answer fn?]])

(def shortcut-shape
  "One keyboard shortcut (groundwork-screens.keys), every key written out:
   :id: its name, :flex/search.
   :keys: the keys, \"Mod+K\", \"Shift+P\", \"?\", \"ArrowLeft\" (Mod is
   Cmd on a Mac, Ctrl elsewhere).
   :event: the event a press dispatches, or nil for a :hold.
   :hold: the event dispatched with true when the key goes down and false
   when it comes up, or nil for an :event.
   :where: :everywhere, an area (a simple keyword: the namespace of the
   page names, :flex for :flex/orders) or a set of page names.
   :group: the text key of its heading in a list of shortcuts.
   :text: the text key of what it does."
  [:map {:closed true}
   [:id :qualified-keyword]
   [:keys :string]
   [:event [:maybe event-shape]]
   [:hold [:maybe event-shape]]
   [:where [:or [:= :everywhere]
                [:and :keyword [:fn {:error/message "should be an area, a keyword with no namespace"} #(nil? (namespace %))]]
                [:set :qualified-keyword]]]
   [:group :qualified-keyword]
   [:text :qualified-keyword]])

(def start-settings-shape
  "Every start's settings, every key required, each in the start it belongs to (answers-, can-i-,
   texts-, pages- and keys-settings-shape below).
   :store: the question store groundwork-screens keeps its answers from, any server's
   (store-shape: five functions; groundwork hands in groundwork-live-updates's).
   :send-write!: (fn [message {:keys [once-key keep-alive?]}]) -> a
   promise of the answer keyed by name, with :groundwork-steps/notes beside it:
   what :groundwork-screens/send sends a write through, with the send's options as
   the send wrote them out (send-options-shape), the same on each retry
   of that send (groundwork: groundwork-bridge's send-message! with the key
   in the idempotency-key header and :keep-alive? as it is). groundwork-bridge's
   send-message!: a promise that doesn't fail for want of an answer; the network, the
   server down, a page that isn't an answer are its :groundwork-steps/no-answer.
   One that throws, or whose promise fails, is a bug: reported as an
   uncaught error is (reportError), and the send's event gets
   :groundwork-steps/failed.
   :retry-writes: {:times n :wait-ms ms}: a send answered :groundwork-steps/no-answer
   is sent again, with the same key, up to :times more, :wait-ms apart, so
   the server saves it once; {:times 0 …} for never. Any other refusal is
   the server's answer, and isn't sent again.
   :pages: the pages the server put in the page, which the address bar is
   followed by (groundwork-screens.routes).
   :questions-of-pages: every page's declaration of the questions it
   needs while it is open, by page name, one for each of :pages and no
   other: (fn [page]) -> questions, page {:name :page :path-params :query};
   (fn [_] []) for a page that needs none.
   :actions-question: the question whose answer says what the person may
   do, for :groundwork-screens/can-i?: the message of groundwork-access's make-my-actions-handler,
   [:groundwork-access/my-actions {}] in groundwork; nil when the app asks none.
   :actions-answer-shape: the shape that question's answer fits (groundwork-access's
   my-actions-answer-shape), which \"can I?\" checks it by; nil when
   :actions-question is nil.
   :shaper: the app's shaper (groundwork-shaped-json.api's make-shaper-from-settings), which the
   answer is checked by: in the browser an id is its text.
   :on-answer-failed: an event, given the question and the failed answer,
   for every answer that failed; nil for none.
   :on-signed-out: an event, given the page the person was on, {:page
   name :params path-params :query query} ({:page nil :params {} :query
   {}} on an address no page has), so that after signing in they land
   there: dispatched once per start, at the first answer (a question's or a
   write's) refused with :signed-out-reason, however many come; nil for
   none.
   :signed-out-reason: the reason a refusal says nobody is signed in by,
   groundwork-access's :groundwork-access/signed-out in groundwork; nil when :on-signed-out
   is nil.
   :on-move: an event, given {:from page :to page}, after every move;
   nil for none.
   :query-shapes-of-pages: every page's query shape, by page name, one for
   each of :pages and no other: a malli map the query's text values are
   read by (groundwork-screens.routes), or nil to keep them text.
   :languages: nil without languages, or {:settings settings
   :language-of-page \"en\"}: groundwork-languages's settings (the server's, from
   the page) and the language the page came in; an address's prefix says
   its language, and a move keeps it.
   :load-module!: (fn [module-name]) -> a promise, settled once a module
   loaded on demand has its stylesheets and code in (browser-build's
   load-module!), for a page whose :module isn't loaded; nil when no page
   names one.
   :placeholder: a component, (fn [page status]), drawn by show-page in
   place of the page while its module loads (:loading) or after it failed
   (:failed); nil when no page names a module.
   :shortcuts: every keyboard shortcut, shortcut-shape each ([] for none),
   checked together: keys that are no keys, one id twice, a key the
   browser keeps, two on the same keys that can work on one page refuse.
   :platform: :mac or :other, which Mod is (Cmd or Ctrl) and how keys
   are shown; groundwork-screens.api/find-platform reads the browser's."
  [:map {:closed true}
   [:store store-shape]
   [:send-write! fn?]
   [:retry-writes [:map {:closed true}
                   [:times [:int {:min 0}]]
                   [:wait-ms [:int {:min 0}]]]]
   [:pages map?]
   [:questions-of-pages [:map-of :qualified-keyword fn?]]
   [:actions-question [:maybe question-shape]]
   [:actions-answer-shape :any]
   [:shaper [some? {:error/message "should be the app's shaper, made by groundwork-shaped-json.api/make-shaper-from-settings"}]]
   [:on-answer-failed [:maybe event-shape]]
   [:on-signed-out [:maybe event-shape]]
   [:signed-out-reason [:maybe :qualified-keyword]]
   [:on-move [:maybe event-shape]]
   [:query-shapes-of-pages [:map-of :qualified-keyword :any]]
   [:languages [:maybe [:map {:closed true}
                        [:settings languages/settings-shape]
                        [:language-of-page :string]]]]
   [:load-module! [:maybe fn?]]
   [:placeholder [:maybe fn?]]
   [:shortcuts [:vector shortcut-shape]]
   [:platform [:enum :mac :other]]])

(defn- find-undeclared-pages-in
  "Every page :pages has and the setting k doesn't, and the other way:
   {k [\"…\"]}, or nil."
  [{:keys [pages] :as settings} k what]
  (let [declared (get settings k)
        missing  (remove (set (keys declared)) (keys pages))
        extra    (remove (set (keys pages)) (keys declared))]
    (when (or (seq missing) (seq extra))
      {k (vec (concat (map #(str "no " what " declared for the page " %) missing)
                      (map #(str "no page " % " in :pages") extra)))})))

(defn- find-undeclared-pages [settings]
  (merge (find-undeclared-pages-in settings :questions-of-pages "questions")
         (find-undeclared-pages-in settings :query-shapes-of-pages "query shape")))

(defn- find-actions-problems
  "An :actions-question needs its answer's shape, and none needs none."
  [{:keys [actions-question actions-answer-shape]}]
  (when (not= (nil? actions-question) (nil? actions-answer-shape))
    {:actions-answer-shape [(if actions-question
                              "the :actions-question's answer needs its shape"
                              "no :actions-question: nil")]}))

(defn- find-signed-out-problems
  "An :on-signed-out needs the reason it hears, and none needs none."
  [{:keys [on-signed-out signed-out-reason]}]
  (when (not= (nil? on-signed-out) (nil? signed-out-reason))
    {:signed-out-reason [(if on-signed-out
                           "the :on-signed-out event needs the reason it is dispatched for"
                           "no :on-signed-out: nil")]}))

(defn- find-module-problems
  "A page that names a module needs :load-module! and :placeholder."
  [{:keys [pages load-module! placeholder]}]
  (when (some :module (vals pages))
    (cond-> nil
      (nil? load-module!) (assoc :load-module! ["a page names a module: say how one loads"])
      (nil? placeholder)  (assoc :placeholder ["a page names a module: say what shows while it loads"]))))

(defn- part-of
  "The closed map of start-settings-shape's entries named ks: one start's settings."
  [ks]
  (into [:map {:closed true}] (filter #(contains? ks (first %))) (drop 2 start-settings-shape)))

(def answers-settings-shape
  ":groundwork-screens/start-answers's settings: the store and the sends."
  (part-of #{:store :send-write! :retry-writes :shaper :on-answer-failed :on-signed-out :signed-out-reason}))

(def can-i-settings-shape
  ":groundwork-screens/start-can-i's settings: the question that says what the person may do."
  (part-of #{:actions-question :actions-answer-shape}))

(def texts-settings-shape
  ":groundwork-screens/start-texts's settings: the page's languages."
  (part-of #{:languages}))

(def keys-settings-shape
  ":groundwork-screens/start-keys's settings: the keyboard shortcuts."
  (part-of #{:shortcuts :platform}))

(def pages-settings-shape
  ":groundwork-screens/start-pages's settings: the pages and the address bar."
  (part-of #{:pages :questions-of-pages :query-shapes-of-pages :on-move :load-module! :placeholder}))

(defn- check [shape more settings]
  (let [errors (if-let [explanation (malli/explain shape settings)]
                 (malli-error/humanize explanation)
                 (more settings))]
    (when errors
      (throw (ex-info (str "The settings have problems: " (pr-str errors))
                      {:type :groundwork-screens/bad-settings :errors errors}))))
  settings)

(defn check-answers-settings
  "Returns the settings; throws {:type :groundwork-screens/bad-settings :errors …} with every
   problem at once when they don't fit, or when only one of :on-signed-out and
   :signed-out-reason is nil."
  [settings]
  (check answers-settings-shape find-signed-out-problems settings))

(defn check-can-i-settings
  "Returns the settings; throws as check-answers-settings when they don't fit, or when only one of
   :actions-question and :actions-answer-shape is given."
  [settings]
  (check can-i-settings-shape find-actions-problems settings))

(defn check-texts-settings
  "Returns the settings; throws as check-answers-settings when they don't fit."
  [settings]
  (check texts-settings-shape (constantly nil) settings))

(defn check-pages-settings
  "Returns the settings; throws as check-answers-settings when they don't fit, when a page in
   :pages declares no questions or query shape or one is declared for a page :pages doesn't have,
   or when a page names a module and :load-module! or :placeholder is nil."
  [settings]
  (check pages-settings-shape #(merge (find-undeclared-pages %) (find-module-problems %)) settings))

(def hold-shape
  "[:groundwork-screens/hold hold]'s hold, every key written out:
   :ask-with: how leaving is asked, :browser-confirm (the browser's
   confirm, the text made when it asks), or an event, the app's own
   dialog, dispatched with {:move :text :args} while the move is held
   back ([:groundwork-screens/leave-anyway move] finishes it).
   :text and :args: a text's key and its args, {} for none, as tr takes
   them: {:text :batches/unsaved :args {:count 3}}."
  [:map {:closed true}
   [:ask-with [:or [:= :browser-confirm] event-shape]]
   [:text :keyword]
   [:args [:map-of :keyword :any]]])

(defn check-hold
  "Returns the hold; throws :groundwork-screens/bad-hold with every problem at once (a
   ready-made text is one: the key and its args are held, so the text
   follows the language)."
  [hold]
  (when-let [explanation (malli/explain hold-shape hold)]
    (let [errors (malli-error/humanize explanation)]
      (throw (ex-info (str "[:groundwork-screens/hold hold] takes how to ask, a text's key and its args, {:ask-with :browser-confirm :text key :args {}}: " (pr-str errors))
                      {:type :groundwork-screens/bad-hold :errors errors}))))
  hold)

(def send-options-shape
  "[:groundwork-screens/send message on-answer options]'s options, every key written
   out:
   :once-key: the write's one-time key, text (make-once-key), made by the
   caller: a form makes it when its draft starts, keeps it beside the
   draft and passes it on every Save of that draft, so the server answers
   a second Save with the first one's answer; a new draft, a new key.
   :keep-alive?: true, the request finishes even when the page closes
   (fetch's keepalive; its body, with the other keepalive requests in
   flight, may not pass 64 KB); false, a plain request."
  [:map {:closed true}
   [:once-key [:string {:min 1}]]
   [:keep-alive? :boolean]])

(defn check-send-options
  "Returns a send's options; throws :groundwork-screens/bad-send with every problem at
   once (none written out among them: a new key for each send would be a
   hidden default)."
  [options]
  (when-let [explanation (malli/explain send-options-shape options)]
    (let [errors (malli-error/humanize explanation)]
      (throw (ex-info (str "[:groundwork-screens/send message on-answer options] takes its options written out, {:once-key (screens/make-once-key) :keep-alive? false}: " (pr-str errors))
                      {:type :groundwork-screens/bad-send :errors errors}))))
  options)

(def following-options-shape
  "start-following-address!'s options (groundwork-screens.routes), every key
   required; :groundwork-screens/start-answers writes them from its own settings.
   :on-page: (fn [page scroll]) now and on every move.
   :query-shapes-of-pages: by page name, every page's and no other: a
   malli map its query's text values are read by, or nil to keep them text.
   :may-leave?: (fn [move]) -> whether to move now, asked before a move to
   another page with the move (move-shape); false keeps the page shown,
   and the move may be finished later (finish-move!); nil when nothing is
   asked.
   :languages: nil without languages, or the functions for the language
   prefix of an address and the language the page came in:
   {:split-language-from-path (fn [path]) -> {:language :path},
    :make-path-in-language (fn [path language]) -> path,
    :language-of-page \"en\"}."
  [:map {:closed true}
   [:on-page fn?]
   [:query-shapes-of-pages [:map-of :qualified-keyword :any]]
   [:may-leave? [:maybe fn?]]
   [:languages [:maybe [:map {:closed true}
                        [:split-language-from-path fn?]
                        [:make-path-in-language fn?]
                        [:language-of-page :string]]]]])

(def move-shape
  "A move :may-leave? is asked about, which finish-move! finishes, every
   key written out. :address: where it goes, path, query and #fragment.
   :way: :push or :replace for a link's or go-to-page!'s move, :history
   for Back or Forward. :index: for :history, the history entry it goes
   to (groundwork-screens's own number of it); nil for the other two."
  [:and
   [:map {:closed true}
    [:address :string]
    [:way [:enum :push :replace :history]]
    [:index [:maybe :int]]]
   [:fn {:error/message "a :history move names its entry's :index; a :push or :replace one, nil"
         :error/path    [:index]}
    (fn [{:keys [way index]}] (= (= :history way) (int? index)))]])

(defn- check-data-for-shape
  "Returns the data; throws {:type kind :errors …} with every problem at
   once when it doesn't fit the shape."
  [what kind shape data]
  (when-let [explanation (malli/explain shape data)]
    (let [errors (malli-error/humanize explanation)]
      (throw (ex-info (str what " have problems: " (pr-str errors))
                      {:type kind :errors errors}))))
  data)

(defn check-following-options
  "The options, and that :query-shapes-of-pages names every page and no
   other: :groundwork-screens/bad-options with every problem at once."
  [pages options]
  (check-data-for-shape "The options" :groundwork-screens/bad-options following-options-shape options)
  (let [declared (set (keys (:query-shapes-of-pages options)))
        missing  (remove declared (keys pages))
        extra    (remove (set (keys pages)) declared)]
    (when (or (seq missing) (seq extra))
      (throw (ex-info (str "The options have problems: :query-shapes-of-pages names "
                           (when (seq missing) (str "no query shape for " (vec missing)))
                           (when (and (seq missing) (seq extra)) " and ")
                           (when (seq extra) (str "pages there are none of " (vec extra))))
                      {:type   :groundwork-screens/bad-options
                       :errors {:query-shapes-of-pages (vec (concat (map #(str "no query shape for the page " %) missing)
                                                                    (map #(str "no page " % " in the pages") extra)))}}))))
  options)

(defn check-move [move]
  (check-data-for-shape "The move" :groundwork-screens/bad-move move-shape move))

(defn check-keys-settings
  "Returns the settings; throws as check-answers-settings when they don't fit, or when the
   shortcuts have problems together (groundwork-screens.keys/find-key-problems), each kind under
   :shortcuts."
  [settings]
  (check keys-settings-shape
         #(when-let [problems (shortcuts/find-key-problems (:shortcuts %))] {:shortcuts problems})
         settings))
