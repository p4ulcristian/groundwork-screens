(ns groundwork-screens.api-test
  "groundwork-screens on node, over groundwork-live-updates's real question store asking through a
   stand-in send-message! that answers at once, notes the tables each
   message read, and fails a name on demand. groundwork-screens.routes, which
   needs a browser's history, is replaced where a test follows pages."
  (:require
   [cljs.test :refer [async deftest is testing]]
   [groundwork-languages.api :as languages]
   [groundwork-live-updates.api :as live-updates]
   [groundwork-screens.live-store :as live-store]
   [groundwork-screens.settings]
   [malli.core]
   [groundwork-screens.routes :as routes]
   [groundwork-screens.answers]
   [groundwork-screens.api :as screens]
   [groundwork-screens.can-i :as can-i]
   [groundwork-screens.pages :as pages]
   [groundwork-screens.views :as views]
   [re-frame.core :as rf]
   [re-frame.db :as rf-db]
   [reagent.ratom :as ratom]
   [groundwork-shaped-json.api :as shaped-json]))

(def ^:private test-shaper
  (shaped-json/make-shaper-from-settings {:most-shapes-kept 100 :most-keys-kept 1000 :exact-decimals nil}))

(def ^:private actions-shape
  "groundwork-access's my-actions-answer-shape, as the app hands it in."
  [:vector [:map {:closed true} [:scope-kind [:maybe :keyword]] [:scope-id [:maybe :uuid]] [:actions [:vector :keyword]]]])

;; A store no server stands behind (settings/store-shape): what any app's own store looks like.
(def ^:private any-store
  {:watch! (fn [_ _] (fn [])) :ask-again! (fn [_]) :changed! (fn [_]) :asking? (fn [_] false) :kept-answer (fn [_] nil)})

(def ^:private store-settings {:gather-changes-ms 10 :keep-unwatched-answers-ms 1000 :ask-again-at-most-every-ms 0})

;; A page someone sees (groundwork-live-updates v0.6.6 asks again only on a seen page).
(def ^:private store-options {:page #js {:visibilityState "visible" :addEventListener (fn [_ _]) :removeEventListener (fn [_ _])}})

(def ^:private not-found
  "A refusal as the send gives it, groundwork-steps's shape."
  {:groundwork-steps/refused :shop/gone :groundwork-steps/data nil :groundwork-steps/request-id "r-1"})

(def ^:private no-answer
  "groundwork-steps's no-answer, as the send gives it when no answer came."
  {:groundwork-steps/refused :groundwork-steps/no-answer :groundwork-steps/data {:http-status nil}})

(def ^:private signed-out
  {:groundwork-steps/refused :groundwork-access/signed-out :groundwork-steps/data nil :groundwork-steps/request-id "r-2"})

(defn- make-stand-in-server
  "A send-message! counting asks by name and answering (answer-of name n),
   noting the tables tables-by-name says the name reads; a name in the
   failing atom is refused (not-found), one in the signed-out atom
   refused signed-out, one in the offline atom gets no answer, as groundwork-bridge's
   send-message! says it: :groundwork-steps/no-answer."
  [tables-by-name answer-of]
  (let [asked     (atom {})
        failing   (atom #{})
        offline   (atom #{})
        out       (atom #{})
        once-keys (atom [])
        send!     (fn [message]
                    (let [[message-name] (first message)
                          n              (get (swap! asked update message-name (fnil inc 0)) message-name)]
                      (if (contains? @offline message-name)
                        (js/Promise.resolve {message-name no-answer})
                        (js/Promise.resolve
                         (cond-> {message-name (cond (contains? @failing message-name) not-found
                                                     (contains? @out message-name)     signed-out
                                                     :else                             (answer-of message-name n))}
                           (contains? tables-by-name message-name)
                           (assoc :groundwork-steps/notes {message-name {:tables (get tables-by-name message-name)}}))))))]
    {:asked         asked
     :failing       failing
     :offline       offline
     :signed-out    out
     :once-keys     once-keys
     :send-message! send!
     :send-write!   (fn [message send-options]
                      (swap! once-keys conj [(ffirst message) (:once-key send-options)])
                      (send! message))}))

(defn- after-ms [ms f] (js/setTimeout f ms))

(defn- drawn-tr
  "screens/tr as a view calls it: inside a reaction (Reagent's reactive
   context), read fresh."
  [message-key args]
  (rf/clear-subscription-cache!)
  (let [drawing (ratom/make-reaction #(screens/tr message-key args) :auto-run true)]
    (try @drawing (finally (ratom/dispose! drawing)))))

(defn- sub
  "A subscription's value now, read fresh outside a screen."
  [query]
  (rf/clear-subscription-cache!)
  @(rf/subscribe query))

;; the tests read subscriptions outside a screen on purpose: re-frame's
;; warning about it is left out, every other warning stays
(rf/set-loggers! {:warn (fn [& args]
                          (when-not (some #(and (string? %) (.includes % "outside of a reactive context")) args)
                            (apply js/console.warn args)))})

(def ^:private heard (atom []))

(rf/reg-event-db :test/heard (fn [db [_ & more]] (swap! heard conj (vec more)) db))

(def ^:private a-move
  "A move the routes ask :may-leave? about: a link's."
  {:address "/orders/7" :way :push :index nil})

(def ^:private start-parts
  "The four starts and their settings' keys (groundwork-screens.settings)."
  [[:groundwork-screens/start-answers [:store :send-write! :retry-writes :shaper :on-answer-failed :on-signed-out :signed-out-reason]]
   [:groundwork-screens/start-can-i [:actions-question :actions-answer-shape]]
   [:groundwork-screens/start-texts [:languages]]
   [:groundwork-screens/start-pages [:pages :questions-of-pages :query-shapes-of-pages :on-move :load-module! :placeholder]]])

(defn- start-all!
  "Every start, each with its part of settings, as groundwork's browser start does."
  [settings]
  (doseq [[event ks] start-parts] (rf/dispatch-sync [event (select-keys settings ks)])))

(defn- start!
  "A fresh db and a started groundwork-screens, following no address; writes go
   through the stand-in's send-message!, unkeyed, unless more-settings
   says :send-write!."
  [send-message! more-settings]
  (reset! rf-db/app-db {})
  (reset! heard [])
  (let [store (live-updates/make-question-store send-message! store-settings store-options)]
    (with-redefs [routes/start-following-address! (fn [_ _] nil)]
      (start-all! (merge {:store             (live-store/of store)
                                               :send-write!       (fn [message _] (send-message! message))
                                               :retry-writes      {:times 0 :wait-ms 0}
                                               :pages             {}
                                               :questions-of-pages {}
                                               :actions-question  nil
                                               :actions-answer-shape nil
                                               :shaper test-shaper
                                               :on-answer-failed  nil
                                               :on-signed-out     nil
                                               :signed-out-reason nil
                                               :on-move           nil
                                               :query-shapes-of-pages {}
                                               :languages         nil
                                               :load-module!      nil
                                               :placeholder       nil}
                                              more-settings)))
    store))

(defn- thrown-data [f]
  (try (f) nil (catch :default e (ex-data e))))

(deftest the-settings-are-required
  (reset! rf-db/app-db {})
  (let [{:keys [type errors]} (thrown-data #(rf/dispatch-sync [:groundwork-screens/start-answers {:pages {} :colour "red"}]))]
    (is (= :groundwork-screens/bad-settings type))
    (is (= #{:store :send-write! :retry-writes :shaper :on-answer-failed :on-signed-out :signed-out-reason :pages :colour}
           (set (keys errors)))
        "every missing key of this start, and the ones that aren't its own, at once"))
  (let [{:keys [type]} (thrown-data #(rf/dispatch-sync [:groundwork-screens/start-pages {}]))]
    (is (= :groundwork-screens/not-started type) "the answers start first"))
  (let [{:keys [type errors]} (thrown-data #(start-all! {:store              any-store
                                                                              :send-write!        identity
                                                                              :retry-writes       {:times 0 :wait-ms 0}
                                                                              :pages              {:orders/page {:address "/orders" :title nil}}
                                                                              :questions-of-pages {:shops/page (fn [_] [])}
                                                                              :actions-question   nil
                                                                              :actions-answer-shape nil
                                                                              :shaper test-shaper
                                                                              :on-answer-failed   nil
                                                                              :on-signed-out      nil
                                                                              :signed-out-reason  nil
                                                                              :on-move            nil
                                                                              :query-shapes-of-pages {:orders/page nil}
                                                                              :languages          nil
                                                                              :load-module!       nil
                                                                              :placeholder        nil}))]
    (is (= :groundwork-screens/bad-settings type))
    (is (= {:questions-of-pages ["no questions declared for the page :orders/page" "no page :shops/page in :pages"]} errors)
        "every page declares its questions, and only pages there are"))
  (let [{:keys [errors]} (thrown-data #(start-all! {:store              any-store
                                                                         :send-write!        identity
                                                                         :retry-writes       {:times 0 :wait-ms 0}
                                                                         :pages              {:orders/page {:address "/orders" :title nil :module "admin"}}
                                                                         :questions-of-pages {:orders/page (fn [_] [])}
                                                                         :actions-question   nil
                                                                         :actions-answer-shape nil
                                                                         :shaper test-shaper
                                                                         :on-answer-failed   nil
                                                                         :on-signed-out      nil
                                                                         :signed-out-reason  nil
                                                                         :on-move            nil
                                                                         :query-shapes-of-pages {}
                                                                         :languages          nil
                                                                         :load-module!       nil
                                                                         :placeholder        nil}))]
    (is (= #{:query-shapes-of-pages :load-module! :placeholder} (set (keys errors)))
        "every page's query shape, and how a page's module loads and what shows meanwhile")))

(deftest the-store-is-five-functions-from-any-server
  (is (nil? (malli.core/explain groundwork-screens.settings/store-shape any-store)) "a store of the app's own")
  (is (some? (malli.core/explain groundwork-screens.settings/store-shape (dissoc any-store :asking?))) "all five or none")
  (is (some? (malli.core/explain groundwork-screens.settings/store-shape {})) "a bare map is no store"))

(deftest nothing-asks-before-the-start
  (reset! rf-db/app-db {})
  (doseq [[event names] [[[:groundwork-screens/watch :orders-page [[:orders/all {}] [:shops/all {}]]] [:orders/all :shops/all]]
                         [[:groundwork-screens/own :orders-page [[:orders/all {}]]] [:orders/all]]
                         [[:groundwork-screens/ask-again [:orders/all {}]] [:orders/all]]
                         [[:groundwork-screens/once-answered [:orders/all {}] [:test/heard]] [:orders/all]]
                         [[:groundwork-screens/once-settled [:orders/all {}] [:test/heard]] [:orders/all]]
                         [[:groundwork-screens/send [:orders/move {:order/id "1"}] [:test/heard] {:once-key (screens/make-once-key) :keep-alive? false}] [:orders/move]]]]
    (let [{:keys [type message-names]} (thrown-data #(rf/dispatch-sync event))]
      (is (= :groundwork-screens/asked-before-start type) (str (first event) " throws"))
      (is (= names message-names) "naming the messages")))
  (is (= "once-settled" (:what (thrown-data #(rf/dispatch-sync [:groundwork-screens/once-settled [:orders/all {}] [:test/heard]]))))
      "and the event")
  (is (= {:type :groundwork-screens/mounted-before-start :element-id "app"}
         (thrown-data #(screens/mount-root! "app" (fn [] [:div]))))
      "nor is a root drawn: its texts would be their keys' names")
  (testing "release asks nothing, so it doesn't throw"
    (is (nil? (thrown-data #(rf/dispatch-sync [:groundwork-screens/release :orders-page]))))))

(deftest the-four-statuses
  (async done
         (let [{:keys [asked failing send-message!]} (make-stand-in-server {:orders/all ["orders"]} (fn [_ n] [n]))
               _ (start! send-message! {:on-answer-failed [:test/heard :failed]})
               q [:orders/all {}]]
           (rf/dispatch-sync [:groundwork-screens/watch :orders-page [q]])
           (is (= {:status :loading} (sub [:groundwork-screens/answer q])) "loading until the first answer")
           (after-ms 20
                     (fn []
                       (is (= {:status :ready :data [1]} (sub [:groundwork-screens/answer q])))
                       (swap! failing conj :orders/all)
                       (rf/dispatch-sync [:groundwork-screens/ask-again q])
                       (after-ms 20
                                 (fn []
                                   (is (= {:status :refresh-error :data [1] :error not-found}
                                          (sub [:groundwork-screens/answer q]))
                                       "a failed refresh keeps the good data")
                                   (is (= [[:failed q not-found]] @heard) "the app hears of it")
                                   (swap! failing disj :orders/all)
                                   (rf/dispatch-sync [:groundwork-screens/ask-again q])
                                   (after-ms 20
                                             (fn []
                                               (is (= {:status :ready :data [3]} (sub [:groundwork-screens/answer q])))
                                               (is (= 3 (:orders/all @asked)))
                                               (done))))))))))

(deftest a-held-answer-is-read-in-an-event-handler
  (async done
         (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))
               _ (start! send-message! {})
               q [:orders/all {}]
               read (atom [])]
           (rf/reg-event-db :test/read-answer (fn [db [_ question]] (swap! read conj (screens/find-answer db question)) db))
           (rf/dispatch-sync [:test/read-answer q])
           (rf/dispatch-sync [:groundwork-screens/watch :orders-page [q]])
           (rf/dispatch-sync [:test/read-answer q])
           (after-ms 20
                     (fn []
                       (rf/dispatch-sync [:test/read-answer q])
                       (is (= [{:status :loading} {:status :loading} {:status :ready :data 1}] @read)
                           "nothing holds it, loading, then ready: the subscription's, without its owners")
                       (is (= (sub [:groundwork-screens/answer q]) (screens/find-answer @rf-db/app-db q)))
                       (done))))))

(deftest a-failed-first-answer-is-an-error-and-asking-again-loads
  (async done
         (let [{:keys [failing send-message!]} (make-stand-in-server {} (fn [_ n] n))
               _ (start! send-message! {})
               q [:orders/one {:order/id "7"}]]
           (swap! failing conj :orders/one)
           (rf/dispatch-sync [:groundwork-screens/watch :order-panel [q]])
           (after-ms 20
                     (fn []
                       (is (= {:status :error :error not-found} (sub [:groundwork-screens/answer q])))
                       (swap! failing disj :orders/one)
                       (rf/dispatch-sync [:groundwork-screens/ask-again q])
                       (is (= {:status :loading} (sub [:groundwork-screens/answer q])) "loading, not the old error")
                       (after-ms 20
                                 (fn []
                                   (is (= {:status :ready :data 2} (sub [:groundwork-screens/answer q])))
                                   (done))))))))

(deftest own-and-release
  (async done
         (let [{:keys [asked send-message!]} (make-stand-in-server {} (fn [_ n] n))
               store (start! send-message! {})
               a     [:orders/all {}]
               b     [:shops/all {}]
               c     [:people/all {}]]
           (rf/dispatch-sync [:groundwork-screens/watch :orders-page [a b]])
           (rf/dispatch-sync [:groundwork-screens/watch :side-panel [b]])
           (after-ms 20
                     (fn []
                       (is (= {:orders/all 1 :shops/all 1} @asked) "a question held twice is watched once")
                       (rf/dispatch-sync [:groundwork-screens/own :orders-page [b c]])
                       (after-ms 20
                                 (fn []
                                   (is (= {:orders/all 1 :shops/all 1 :people/all 1} @asked)
                                       "what it keeps isn't asked again; the new one is")
                                   (is (= {:status :loading} (sub [:groundwork-screens/answer a])) "the one let go is dropped")
                                   (is (= 1 (live-updates/find-kept-answer store a)) "groundwork-live-updates keeps its answer a while")
                                   (rf/dispatch-sync [:groundwork-screens/release :orders-page])
                                   (is (= {:status :ready :data 1} (sub [:groundwork-screens/answer b])) "the side panel still holds it")
                                   (is (= {:status :loading} (sub [:groundwork-screens/answer c])))
                                   (rf/dispatch-sync [:groundwork-screens/watch :orders-page [a]])
                                   (after-ms 20
                                             (fn []
                                               (is (= {:status :ready :data 2} (sub [:groundwork-screens/answer a]))
                                                   "held again: groundwork-live-updates's kept answer, then the fresh one")
                                               (done))))))))))

(deftest once-answered
  (async done
         (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))
               _ (start! send-message! {})
               q [:orders/one {:order/id "7"}]]
           (rf/dispatch-sync [:groundwork-screens/once-answered q [:test/heard :nothing-holds-it]])
           (rf/dispatch-sync [:groundwork-screens/watch :order-form [q]])
           (rf/dispatch-sync [:groundwork-screens/once-answered q [:test/heard :waited]])
           (after-ms 20
                     (fn []
                       (rf/dispatch-sync [:groundwork-screens/once-answered q [:test/heard :now]])
                       (after-ms 10
                                 (fn []
                                   (is (= [[:waited 1] [:now 1]] @heard)
                                       "told once with the answer, or at once when it is there; nothing for a question nothing holds")
                                   (done))))))))

(rf/reg-event-fx :test/then-once-answered
                 (fn [_ [_ question tag]]
                   {:fx [[:dispatch [:groundwork-screens/once-answered question [:test/heard tag]]]]}))

(deftest once-answered-waits-for-an-answer-on-its-way
  (async done
         (let [{:keys [send-message!]} (make-stand-in-server {:orders/all ["orders"] :orders/move ["orders"]} (fn [_ n] n))
               _ (start! send-message! {})
               q [:orders/all {}]]
           (rf/dispatch-sync [:groundwork-screens/watch :orders-page [q]])
           (after-ms 20
                     (fn []
                       (is (= {:status :ready :data 1} (sub [:groundwork-screens/answer q])))
                       (rf/dispatch-sync [:groundwork-screens/ask-again q])
                       (rf/dispatch-sync [:groundwork-screens/once-answered q [:test/heard :asked-again]])
                       (is (= [] @heard) "out now: it waits, not told the old data")
                       (after-ms 20
                                 (fn []
                                   (is (= [[:asked-again 2]] @heard) "told the fresh answer")
                                   (reset! heard [])
                                   (rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "7"}] [:test/then-once-answered q :after-write] {:once-key (screens/make-once-key) :keep-alive? false}])
                                   (after-ms 40
                                             (fn []
                                               (is (= [[:after-write 3]] @heard)
                                                   "after a write that touched its table: the answer the write's change asked for")
                                               (done))))))))))

(deftest once-settled-tells-how-it-settled-now
  (async done
         (let [{:keys [failing send-message!]} (make-stand-in-server {} (fn [_ n] n))
               _       (start! send-message! {})
               good    [:orders/one {:order/id "7"}]
               refused [:shops/one {:shop/id "s-1"}]]
           (swap! failing conj :shops/one)
           (rf/dispatch-sync [:groundwork-screens/watch :wizard [good refused]])
           (after-ms 20
                     (fn []
                       (rf/dispatch-sync [:groundwork-screens/once-settled good [:test/heard :ready]])
                       (rf/dispatch-sync [:groundwork-screens/once-settled refused [:test/heard :error]])
                       (after-ms 10
                                 (fn []
                                   (is (= [[:ready {:status :ready :data 1}] [:error {:status :error :error not-found}]] @heard)
                                       "settled: told at once, good data or the refusal, in send's shape")
                                   (reset! heard [])
                                   (swap! failing conj :orders/one)
                                   (rf/dispatch-sync [:groundwork-screens/ask-again good])
                                   (after-ms 20
                                             (fn []
                                               (is (= {:status :refresh-error :data 1 :error not-found} (sub [:groundwork-screens/answer good])))
                                               (rf/dispatch-sync [:groundwork-screens/once-settled good [:test/heard :refresh-error]])
                                               (after-ms 10
                                                         (fn []
                                                           (is (= [[:refresh-error {:status :error :error not-found}]] @heard)
                                                               "a refresh-error settled on its refusal: told the error, not the old data")
                                                           (done))))))))))))

(deftest once-settled-waits-for-the-next-answer-good-or-refused
  (async done
         (let [{:keys [failing send-message!]} (make-stand-in-server {} (fn [_ n] n))
               _       (start! send-message! {})
               good    [:orders/one {:order/id "7"}]
               refused [:shops/one {:shop/id "s-1"}]]
           (swap! failing conj :shops/one)
           (rf/dispatch-sync [:groundwork-screens/once-settled good [:test/heard :nothing-holds-it]])
           (rf/dispatch-sync [:groundwork-screens/watch :wizard [good refused]])
           (rf/dispatch-sync [:groundwork-screens/once-settled good [:test/heard :waited-good]])
           (rf/dispatch-sync [:groundwork-screens/once-settled refused [:test/heard :waited-refused]])
           (after-ms 20
                     (fn []
                       (is (= [[:waited-good {:status :ready :data 1}] [:waited-refused {:status :error :error not-found}]] @heard)
                           "loading: told by the next answer, good or refused; nothing for a question nothing holds")
                       (reset! heard [])
                       (rf/dispatch-sync [:groundwork-screens/ask-again good])
                       (rf/dispatch-sync [:groundwork-screens/once-settled good [:test/heard :fresher-coming]])
                       (is (= [] @heard) "a fresher answer on its way: it waits, not told the data there")
                       (after-ms 20
                                 (fn []
                                   (is (= [[:fresher-coming {:status :ready :data 2}]] @heard) "told the fresh answer")
                                   (reset! heard [])
                                   (rf/dispatch-sync [:groundwork-screens/ask-again good])
                                   (rf/dispatch-sync [:groundwork-screens/ask-again refused])
                                   (after-ms 20
                                             (fn []
                                               (is (= {:status :ready :data 3} (sub [:groundwork-screens/answer good])))
                                               (is (= [] @heard) "told only once: later answers tell no one")
                                               (done))))))))))

(deftest once-settled-let-go-before-settling-tells-nothing
  (async done
         (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))
               _ (start! send-message! {})
               q [:orders/one {:order/id "7"}]]
           (rf/dispatch-sync [:groundwork-screens/watch :wizard [q]])
           (rf/dispatch-sync [:groundwork-screens/once-settled q [:test/heard :let-go]])
           (rf/dispatch-sync [:groundwork-screens/once-answered q [:test/heard :let-go-answered]])
           (rf/dispatch-sync [:groundwork-screens/release :wizard])
           (rf/dispatch-sync [:groundwork-screens/watch :wizard [q]])
           (after-ms 20
                     (fn []
                       (is (= :ready (:status (sub [:groundwork-screens/answer q]))) "held again, and answered")
                       (is (= [] @heard) "the waiters of the question let go were dropped, both kinds")
                       (done))))))

(deftest once-answered-is-unchanged-beside-once-settled
  (async done
         (let [{:keys [failing send-message!]} (make-stand-in-server {} (fn [_ n] n))
               _ (start! send-message! {})
               q [:orders/one {:order/id "7"}]]
           (rf/dispatch-sync [:groundwork-screens/watch :wizard [q]])
           (rf/dispatch-sync [:groundwork-screens/once-answered q [:test/heard :answered]])
           (rf/dispatch-sync [:groundwork-screens/once-settled q [:test/heard :settled]])
           (after-ms 20
                     (fn []
                       (is (= [[:answered 1] [:settled {:status :ready :data 1}]] @heard)
                           "a good answer tells both, each in its own shape")
                       (reset! heard [])
                       (swap! failing conj :orders/one)
                       (rf/dispatch-sync [:groundwork-screens/ask-again q])
                       (rf/dispatch-sync [:groundwork-screens/once-answered q [:test/heard :answered]])
                       (rf/dispatch-sync [:groundwork-screens/once-settled q [:test/heard :settled]])
                       (after-ms 20
                                 (fn []
                                   (is (= [[:settled {:status :error :error not-found}]] @heard)
                                       "a refusal tells once-settled; once-answered's waiter is dropped, as before")
                                   (reset! heard [])
                                   (swap! failing disj :orders/one)
                                   (rf/dispatch-sync [:groundwork-screens/ask-again q])
                                   (after-ms 20
                                             (fn []
                                               (is (= [] @heard) "the dropped once-answered waiter isn't told the next good answer")
                                               (done))))))))))

(defn- answer-later
  "The stand-in's send-message!, answering ms later: the ask stays out a
   while."
  [send-message! ms]
  (fn [message]
    (js/Promise. (fn [resolve _] (js/setTimeout #(resolve (send-message! message)) ms)))))

(defn- make-hand-answered-server
  "A send-message! whose asks stay out until the test answers them, in
   the order asked: (answer-next! data)."
  []
  (let [pending (atom [])]
    {:send-message! (fn [message]
                      (let [[message-name] (first message)]
                        (js/Promise. (fn [resolve _] (swap! pending conj #(resolve {message-name %}))))))
     :answer-next!  (fn [data]
                      (let [answer! (first @pending)]
                        (swap! pending (comp vec rest))
                        (answer! data)))}))

(rf/reg-event-fx :test/read-it-fresh
                 (fn [_ [_ owner question]]
                   {:fx [[:dispatch [:groundwork-screens/release owner]]
                         [:dispatch [:groundwork-screens/watch owner [question]]]
                         [:dispatch [:groundwork-screens/once-settled question [:test/heard :settled]]]
                         [:dispatch [:groundwork-screens/once-answered question [:test/heard :answered]]]]}))

(deftest held-again-the-waiters-wait-for-the-fresh-answer
  (async done
         (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))
               _ (start! send-message! {})
               q [:orders/one {:order/id "7"}]]
           (rf/dispatch-sync [:groundwork-screens/own :wizard [q]])
           (after-ms 20
                     (fn []
                       (rf/dispatch-sync [:groundwork-screens/own :wizard []])
                       (rf/dispatch-sync [:groundwork-screens/own :wizard [q]])
                       (rf/dispatch-sync [:groundwork-screens/once-settled q [:test/heard :settled]])
                       (rf/dispatch-sync [:groundwork-screens/once-answered q [:test/heard :answered]])
                       (after-ms 20
                                 (fn []
                                   (is (= [[:answered 2] [:settled {:status :ready :data 2}]] @heard)
                                       "let go, held again: told the fresh answer, not groundwork-live-updates's kept one")
                                   (reset! heard [])
                                   (rf/dispatch-sync [:groundwork-screens/once-settled q [:test/heard :settled-now]])
                                   (rf/dispatch-sync [:groundwork-screens/once-answered q [:test/heard :answered-now]])
                                   (after-ms 10
                                             (fn []
                                               (is (= [[:settled-now {:status :ready :data 2}] [:answered-now 2]] @heard)
                                                   "settled, nothing asked: told at once, as before")
                                               (done))))))))))

(deftest released-and-watched-in-one-step-the-waiters-wait-for-the-fresh-answer
  (async done
         (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))
               _ (start! (answer-later send-message! 15) {})
               q [:orders/one {:order/id "7"}]]
           (rf/dispatch-sync [:groundwork-screens/watch :wizard [q]])
           (after-ms 30
                     (fn []
                       (rf/dispatch-sync [:test/read-it-fresh :wizard q])
                       (after-ms 5
                                 (fn []
                                   (is (= {:status :ready :data 1} (sub [:groundwork-screens/answer q]))
                                       "the kept answer is shown while the fresh one comes")
                                   (is (= [] @heard) "the waiters wait: a fresh ask is out")
                                   (after-ms 30
                                             (fn []
                                               (is (= {:status :ready :data 2} (sub [:groundwork-screens/answer q])))
                                               (is (= [[:answered 2] [:settled {:status :ready :data 2}]] @heard)
                                                   "told the fresh answer")
                                               (done))))))))))

(deftest held-again-a-kept-refusal-is-shown-and-once-settled-waits
  (async done
         (let [{:keys [failing send-message!]} (make-stand-in-server {} (fn [_ n] n))
               _ (start! (answer-later send-message! 15) {})
               q [:shops/one {:shop/id "s-1"}]]
           (swap! failing conj :shops/one)
           (rf/dispatch-sync [:groundwork-screens/watch :wizard [q]])
           (after-ms 30
                     (fn []
                       (swap! failing disj :shops/one)
                       (rf/dispatch-sync [:groundwork-screens/release :wizard])
                       (rf/dispatch-sync [:groundwork-screens/watch :wizard [q]])
                       (rf/dispatch-sync [:groundwork-screens/once-settled q [:test/heard :settled]])
                       (after-ms 5
                                 (fn []
                                   (is (= {:status :error :error not-found} (sub [:groundwork-screens/answer q]))
                                       "the kept refusal is shown, its status as before")
                                   (rf/dispatch-sync [:groundwork-screens/once-settled q [:test/heard :settled-later]])
                                   (is (= [] @heard) "neither waiter is told the kept refusal")
                                   (after-ms 30
                                             (fn []
                                               (is (= [[:settled {:status :ready :data 2}] [:settled-later {:status :ready :data 2}]] @heard)
                                                   "both told the fresh answer")
                                               (done))))))))))

(deftest an-answer-from-before-the-question-was-held-again-tells-no-waiter
  (async done
         (let [{:keys [send-message! answer-next!]} (make-hand-answered-server)
               _ (start! send-message! {})
               q [:orders/one {:order/id "7"}]]
           (rf/dispatch-sync [:groundwork-screens/watch :wizard [q]])
           ;; the answer lands in groundwork-live-updates; its event is still queued in
           ;; re-frame when the flow lets go and holds the question again
           (answer-next! 1)
           (js/queueMicrotask
            (fn []
              (rf/dispatch-sync [:groundwork-screens/release :wizard])
              (rf/dispatch-sync [:groundwork-screens/watch :wizard [q]])
              (rf/dispatch-sync [:groundwork-screens/once-settled q [:test/heard :settled]])
              (rf/dispatch-sync [:groundwork-screens/once-answered q [:test/heard :answered]])
              (after-ms 10
                        (fn []
                          (is (= {:status :ready :data 1} (sub [:groundwork-screens/answer q])) "shown")
                          (is (= [] @heard) "the ask asked again after the one out lands is on its way")
                          (answer-next! 2)
                          (after-ms 10
                                    (fn []
                                      (is (= [[:answered 2] [:settled {:status :ready :data 2}]] @heard)
                                          "told the answer asked after it was held again")
                                      (done))))))))))

(deftest a-write-asks-again-what-it-touched
  (async done
         (let [{:keys [asked failing offline send-message!]}
               (make-stand-in-server {:orders/all ["orders"] :shops/all ["shops"] :orders/move ["orders" "order_moves"]}
                                     (fn [message-name n] (if (= :orders/move message-name) {:moved n} n)))
               _ (start! send-message! {})]
           (rf/dispatch-sync [:groundwork-screens/watch :orders-page [[:orders/all {}] [:shops/all {}]]])
           (after-ms 20
                     (fn []
                       (rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "7"}] [:test/heard :moved] {:once-key (screens/make-once-key) :keep-alive? false}])
                       (after-ms 40
                                 (fn []
                                   (is (= [[:moved {:status :ready :data {:moved 1}}]] @heard))
                                   (is (= {:orders/all 2 :shops/all 1 :orders/move 1} @asked)
                                       "the write's tables are asked again; others aren't")
                                   (is (= {:status :ready :data 2} (sub [:groundwork-screens/answer [:orders/all {}]])))
                                   (reset! heard [])
                                   (swap! failing conj :orders/move)
                                   (rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "7"}] [:test/heard :moved] {:once-key (screens/make-once-key) :keep-alive? false}])
                                   (after-ms 40
                                             (fn []
                                               (is (= [[:moved {:status :error :error not-found}]] @heard))
                                               (is (= 2 (:orders/all @asked)) "a failed write asks nothing again")
                                               (reset! heard [])
                                               (reset! offline #{:orders/move})
                                               (rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "7"}] nil {:once-key (screens/make-once-key) :keep-alive? false}])
                                               (rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "7"}] [:test/heard :moved] {:once-key (screens/make-once-key) :keep-alive? false}])
                                               (after-ms 40
                                                         (fn []
                                                           (is (= [[:moved {:status :error :error no-answer}]] @heard)
                                                               "no answer is an error; nil means no event")
                                                           (done))))))))))))

(deftest a-write-carries-a-one-time-key-kept-across-its-retries
  (async done
         (let [{:keys [offline failing once-keys send-message! send-write!]}
               (make-stand-in-server {:orders/move ["orders"]} (fn [_ n] {:moved n}))
               _ (start! send-message! {:send-write! send-write! :retry-writes {:times 2 :wait-ms 5}})]
           (rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "7"}] [:test/heard :first] {:once-key "draft-1" :keep-alive? false}])
           (rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "7"}] [:test/heard :second] {:once-key "draft-1" :keep-alive? false}])
           (rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "8"}] [:test/heard :third] {:once-key "draft-2" :keep-alive? false}])
           (after-ms 30
                     (fn []
                       (is (= ["draft-1" "draft-1" "draft-2"] (map second @once-keys))
                           "the key the caller wrote out: a second Save of the same draft is the same write")
                       (is (string? (screens/make-once-key)))
                       (is (not= (screens/make-once-key) (screens/make-once-key)) "a fresh key each time one is made")
                       (reset! once-keys [])
                       (reset! heard [])
                       (reset! offline #{:orders/move})
                       (after-ms 7 #(reset! offline #{}))
                       (rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "7"}] [:test/heard :retried] {:once-key (screens/make-once-key) :keep-alive? false}])
                       (after-ms 40
                                 (fn []
                                   (is (<= 2 (count @once-keys) 3) "sent again while it got no answer")
                                   (is (= 1 (count (set (map second @once-keys)))) "with the same key each time")
                                   (is (= [[:retried :ready]] (map (juxt first (comp :status second)) @heard))
                                       "and its event told the answer once")
                                   (reset! once-keys [])
                                   (reset! heard [])
                                   (reset! offline #{:orders/move})
                                   (rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "7"}] [:test/heard :gave-up] {:once-key (screens/make-once-key) :keep-alive? false}])
                                   (after-ms 40
                                             (fn []
                                               (is (= 3 (count @once-keys)) "the first try and :times more")
                                               (is (= [[:gave-up {:status :error :error no-answer}]] @heard))
                                               (reset! once-keys [])
                                               (reset! heard [])
                                               (reset! offline #{})
                                               (reset! failing #{:orders/move})
                                               (rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "7"}] [:test/heard :refused] {:once-key (screens/make-once-key) :keep-alive? false}])
                                               (after-ms 40
                                                         (fn []
                                                           (is (= 1 (count @once-keys)) "a refusal is the server's answer: not sent again")
                                                           (is (= [[:refused {:status :error :error not-found}]] @heard))
                                                           (done))))))))))))

(deftest a-send-writes-out-its-options
  (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))
        sent                    (atom [])
        _                       (start! send-message! {:send-write! (fn [message options] (swap! sent conj options) (send-message! message))})]
    (testing "no options, a missing key or an unknown one: refused, named"
      (is (= :groundwork-screens/bad-send (:type (thrown-data #(rf/dispatch-sync [:groundwork-screens/send [:orders/move {}] nil]))))
          "none: a new key for each send would be a hidden default")
      (is (= {:keep-alive? ["missing required key"]}
             (:errors (thrown-data #(rf/dispatch-sync [:groundwork-screens/send [:orders/move {}] nil {:once-key "k"}])))))
      (is (= {:once-key ["should be at least 1 character"] :colour ["disallowed key"]}
             (:errors (thrown-data #(rf/dispatch-sync [:groundwork-screens/send [:orders/move {}] nil {:once-key "" :keep-alive? false :colour 1}])))))
      (is (= [] @sent) "nothing sent"))
    (testing "the options go to :send-write! as written"
      (rf/dispatch-sync [:groundwork-screens/send [:orders/move {}] nil {:once-key "k-1" :keep-alive? true}])
      (is (= [{:once-key "k-1" :keep-alive? true}] @sent)))))

(defn- with-reported-errors
  "Runs (f), which calls done when finished, with the browser's
   reportError kept in reported; put back by (f)'s done."
  [reported f]
  (let [had? (exists? js/reportError)
        was  (when had? js/reportError)]
    (set! (.-reportError js/globalThis) #(swap! reported conj %))
    (f (fn [] (if had? (set! (.-reportError js/globalThis) was) (js-delete js/globalThis "reportError"))))))

(def ^:private send-failed
  "groundwork-steps's :groundwork-steps/failed, as the browser answers a send that threw or failed."
  {:groundwork-steps/refused :groundwork-steps/failed :groundwork-steps/data nil})

(deftest a-send-that-throws-or-fails-is-a-failed-answer
  (async done
         (let [reported (atom [])
               sends    (atom 0)
               failure  (atom nil)
               _        (start! (:send-message! (make-stand-in-server {} (fn [_ n] n)))
                                {:send-write!  (fn [_ _]
                                                 (swap! sends inc)
                                                 (case @failure
                                                   :throw  (throw (ex-info "params don't fit" {:type :test/thrown}))
                                                   :reject (js/Promise.reject (ex-info "rejected" {:type :test/rejected}))))
                                 :retry-writes {:times 2 :wait-ms 1}})]
           (with-reported-errors reported
             (fn [put-back!]
               (reset! failure :throw)
               (is (nil? (thrown-data #(rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "7"}] [:test/heard :thrown]
                                                          {:once-key (screens/make-once-key) :keep-alive? false}])))
                   "nothing throws out of the send")
               (after-ms 30
                         (fn []
                           (is (= [[:thrown {:status :error :error send-failed}]] @heard)
                               "a send that throws: its event gets the failed answer")
                           (is (= [:test/thrown] (mapv (comp :type ex-data) @reported)) "reported as an uncaught error is")
                           (is (= 1 @sends) "a bug isn't sent again")
                           (reset! heard [])
                           (reset! reported [])
                           (reset! sends 0)
                           (reset! failure :reject)
                           (rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "7"}] [:test/heard :rejected]
                                              {:once-key (screens/make-once-key) :keep-alive? false}])
                           (after-ms 30
                                     (fn []
                                       (is (= [[:rejected {:status :error :error send-failed}]] @heard)
                                           "a send whose promise fails: the same")
                                       (is (= [:test/rejected] (mapv (comp :type ex-data) @reported)))
                                       (is (= 1 @sends))
                                       (put-back!)
                                       (done))))))))))

(defn- settled-at-once
  "A promise settled already with value, whose then runs its callback at
   once and gives another such promise: a test harness's own."
  [value]
  #js {:then (fn [on-fulfilled _] (settled-at-once (if on-fulfilled (on-fulfilled value) value)))})

(deftest a-sends-own-promise-is-chained-with-no-extra-turn
  (let [told  (atom [])
        _     (start! (:send-message! (make-stand-in-server {} (fn [_ n] n)))
                      {:send-write! (fn [_ _] (settled-at-once {:orders/move {:moved 1}}))})]
    (with-redefs [rf/dispatch #(swap! told conj %)]
      (rf/dispatch-sync [:groundwork-screens/send [:orders/move {}] [:test/heard :moved] {:once-key "k" :keep-alive? false}]))
    (is (= [[:test/heard :moved {:status :ready :data {:moved 1}}]] @told)
        "the answer is told in the same step the send's promise gives it")))

(deftest a-send-without-a-promise-is-a-failed-answer
  (async done
         (let [reported (atom [])
               _        (start! (:send-message! (make-stand-in-server {} (fn [_ n] n)))
                                {:send-write! (fn [_ _] {:orders/move {:moved 1}})})]
           (with-reported-errors reported
             (fn [put-back!]
               (rf/dispatch-sync [:groundwork-screens/send [:orders/move {}] [:test/heard :plain] {:once-key "k" :keep-alive? false}])
               (after-ms 20
                         (fn []
                           (put-back!)
                           (is (= [[:plain {:status :error :error send-failed}]] @heard))
                           (is (= [:groundwork-screens/send-without-promise] (mapv (comp :type ex-data) @reported)))
                           (done))))))))

(deftest a-send-that-throws-is-shown-in-the-console-without-report-error
  (async done
         (let [logged (atom [])
               error! (.-error js/console)
               had?   (exists? js/reportError)
               was    (when had? js/reportError)
               _      (start! (:send-message! (make-stand-in-server {} (fn [_ n] n)))
                              {:send-write! (fn [_ _] (throw (ex-info "thrown" {:type :test/thrown})))})]
           (when had? (js-delete js/globalThis "reportError"))
           (set! (.-error js/console) #(swap! logged conj %))
           (rf/dispatch-sync [:groundwork-screens/send [:orders/move {}] [:test/heard :thrown] {:once-key "k" :keep-alive? false}])
           (after-ms 20
                     (fn []
                       (set! (.-error js/console) error!)
                       (when had? (set! (.-reportError js/globalThis) was))
                       (is (= [[:thrown {:status :error :error send-failed}]] @heard))
                       (is (= [:test/thrown] (mapv (comp :type ex-data) @logged)))
                       (done))))))

(deftest a-write-without-notes-asks-again-everything-watched
  (async done
         (let [{:keys [asked send-message!]} (make-stand-in-server {:orders/all ["orders"] :shops/all ["shops"]}
                                                                   (fn [_ n] n))
               _ (start! send-message! {})]
           (rf/dispatch-sync [:groundwork-screens/watch :orders-page [[:orders/all {}] [:shops/all {}]]])
           (after-ms 20
                     (fn []
                       (rf/dispatch-sync [:groundwork-screens/send [:orders/import {}] nil {:once-key (screens/make-once-key) :keep-alive? false}])
                       (after-ms 30
                                 (fn []
                                   (is (= {:orders/all 2 :shops/all 2 :orders/import 1} @asked))
                                   (done))))))))

(deftest can-i
  (async done
         (let [shop  #uuid "5b000000-0000-4000-8000-000000000001"
               other #uuid "5b000000-0000-4000-8000-000000000002"
               {:keys [send-message!]}
               (make-stand-in-server {} (fn [_ _] [{:scope-kind :shop :scope-id (str shop) :actions [:orders/see :orders/edit]}   ; ids are text in the browser
                                                   {:scope-kind :shop :scope-id (str other) :actions [:orders/see]}
                                                   {:scope-kind nil :scope-id nil :actions [:profile/edit]}]))
               _ (start! send-message! {:actions-question [:people/actions {}] :actions-answer-shape actions-shape})]
           (is (false? (sub [:groundwork-screens/can-i? :orders/see [:shop shop]])) "no until the answer is there")
           (after-ms 20
                     (fn []
                       (is (true? (sub [:groundwork-screens/can-i? :orders/edit [:shop shop]])))
                       (is (true? (sub [:groundwork-screens/can-i? :orders/edit [:shop (str shop)]])) "an id and its text are one")
                       (is (false? (sub [:groundwork-screens/can-i? :orders/edit [:shop other]])))
                       (is (false? (sub [:groundwork-screens/can-i? :orders/edit [:workshop shop]])) "the kind counts")
                       (is (true? (sub [:groundwork-screens/can-i? :orders/see [[:shop shop] [:shop other]]])) "in every one")
                       (is (false? (sub [:groundwork-screens/can-i? :orders/edit [[:shop shop] [:shop other]]])))
                       (is (false? (sub [:groundwork-screens/can-i? :orders/see []])) "an empty list is no")
                       (is (true? (sub [:groundwork-screens/can-i? :profile/edit [:shop other]])) "nil kind and id: every scope")
                       (rf/dispatch-sync [:groundwork-screens/release :orders-page])
                       (is (true? (sub [:groundwork-screens/can-i? :orders/see [:shop shop]])) "the start's owner keeps it")
                       (is (false? (can-i/can-i? nil :orders/see [:shop shop])) "no answer, no")
                       (swap! rf-db/app-db assoc-in [:groundwork-screens :answers [:people/actions {}] :data] [{:scope-kind :shop :scope-id shop}])
                       (is (false? (sub [:groundwork-screens/can-i? :orders/see [:shop shop]])) "an answer that doesn't fit its shape: no")
                       (done))))))

(deftest pages-are-re-frame-data
  (async done
         (let [{:keys [asked send-message!]} (make-stand-in-server {} (fn [_ n] n))
               store     (live-updates/make-question-store send-message! store-settings store-options)
               on-page*  (atom nil)
               scrolled  (atom [])
               orders    {:name :orders/page :page {:address "/orders" :title "Orders" :name :orders/page}
                          :path-params {} :query {}}
               order     {:name :orders/order :page {:address "/orders/:order-id" :title "Order" :name :orders/order}
                          :path-params {:order-id "7"} :query {}}]
           (reset! rf-db/app-db {})
           (reset! heard [])
           (with-redefs [routes/start-following-address! (fn [pages {:keys [on-page query-shapes-of-pages may-leave? languages]}]
                                                             (is (= #{:orders/page :orders/order} (set (keys pages))))
                                                             (is (= {:orders/page [:map [:tab :keyword]] :orders/order nil} query-shapes-of-pages))
                                                             (is (fn? may-leave?))
                                                             (is (= "/de/orders" ((:make-path-in-language languages) "/orders" "de"))
                                                                 "groundwork-languages's rules, from its settings")
                                                             (is (= "en" (:language-of-page languages)))
                                                             (reset! on-page* #(on-page % :keep)))
                         routes/scroll-as-told!          (fn [scroll] (swap! scrolled conj scroll))]
             (start-all! {:store             (live-store/of store)
                                               :send-write!       (fn [message _] (send-message! message))
                                               :retry-writes      {:times 0 :wait-ms 0}
                                               :pages             {:orders/page  {:address "/orders" :title "Orders"}
                                                                   :orders/order {:address "/orders/:order-id" :title "Order"}}
                                               :questions-of-pages {:orders/page  (fn [_] [[:orders/all {}] [:shops/all {}]])
                                                                    :orders/order (fn [{:keys [path-params]}]
                                                                                    [[:orders/one {:order/id (:order-id path-params)}]
                                                                                     [:shops/all {}]])}
                                               :actions-question  nil
                                               :actions-answer-shape nil
                                               :shaper test-shaper
                                               :on-answer-failed  nil
                                               :on-signed-out     nil
                                               :signed-out-reason nil
                                               :on-move           [:test/heard :moved]
                                               :query-shapes-of-pages {:orders/page [:map [:tab :keyword]] :orders/order nil}
                                               :languages         {:settings       {:languages [{:code "en" :name "English"} {:code "de" :name "Deutsch"}] :default "en" :cookie-name nil
                                                                                      :preview-languages [] :fallback-language "en"
                                                                                      :catalogs-path "i18n"}
                                                                   :language-of-page "en"}
                                               :load-module!      nil
                                               :placeholder       nil}))
           (@on-page* orders)
           (after-ms 20
                     (fn []
                       (is (= orders (sub [:groundwork-screens/page])))
                       (is (= {:orders/all 1 :shops/all 1} @asked) "the page's questions, asked on arrival")
                       (@on-page* order)
                       (after-ms 20
                                 (fn []
                                   (is (= {:orders/all 1 :shops/all 1 :orders/one 1} @asked)
                                       "what the next page shares is kept, not asked again")
                                   (is (= {:status :loading} (sub [:groundwork-screens/answer [:orders/all {}]])) "the rest let go")
                                   (@on-page* nil)
                                   (after-ms 20
                                             (fn []
                                               (is (nil? (sub [:groundwork-screens/page])) "an address no page has")
                                               (is (= {:status :loading} (sub [:groundwork-screens/answer [:shops/all {}]])))
                                               (is (= [[:moved {:from nil :to orders}]
                                                       [:moved {:from orders :to order}]
                                                       [:moved {:from order :to nil}]]
                                                      @heard))
                                               (let [moved (atom nil)]
                                                 (with-redefs [routes/go-to-page! (fn [& args] (reset! moved (vec args)))]
                                                   (rf/dispatch-sync [:groundwork-screens/go-to :orders/order {:order-id "8"} {:tab :notes} :replace]))
                                                 (is (= [:orders/order {:order-id "8"} {:tab :notes} :replace] @moved) "the way passed on as written"))
                                               (done))))))))))

(defn- start-following!
  "A started groundwork-screens over these pages, following a stand-in address bar:
   returns (fn [page scroll]), the routes' on-page."
  [send-message! pages questions-of-pages more-settings]
  (reset! rf-db/app-db {})
  (reset! heard [])
  (let [on-page (atom nil)
        store   (live-updates/make-question-store send-message! store-settings store-options)]
    (with-redefs [routes/start-following-address! (fn [_ options] (reset! on-page (:on-page options)))]
      (start-all! (merge {:store                 (live-store/of store)
                                               :send-write!           (fn [message _] (send-message! message))
                                               :retry-writes          {:times 0 :wait-ms 0}
                                               :pages                 pages
                                               :questions-of-pages    questions-of-pages
                                               :actions-question      nil
                                               :actions-answer-shape nil
                                               :shaper test-shaper
                                               :on-answer-failed      nil
                                               :on-signed-out         nil
                                               :signed-out-reason     nil
                                               :on-move               nil
                                               :query-shapes-of-pages (update-vals pages (constantly nil))
                                               :languages             nil
                                               :load-module!          nil
                                               :placeholder           nil}
                                              more-settings)))
    @on-page))

(defn- arrive! [page scroll]
  (rf/dispatch-sync [:groundwork-screens/-arrived page scroll]))

(defn- catch-scrolls!
  "Every scroll groundwork-screens makes, into an atom, until (stop)."
  [scrolls]
  (let [scroll-after-drawing! views/scroll-after-drawing!]
    (set! views/scroll-after-drawing! #(swap! scrolls conj %))
    #(set! views/scroll-after-drawing! scroll-after-drawing!)))

(deftest a-change-of-only-the-query-keeps-what-it-still-asks
  (async done
         (let [{:keys [asked send-message!]} (make-stand-in-server {} (fn [_ n] n))
               orders  {:orders/list {:address "/orders" :title nil}}
               _       (start-following! send-message! orders
                                         {:orders/list (fn [{:keys [query]}] [[:orders/all {}] [:orders/of-stage {:stage (:stage query)}]])}
                                         {})
               page    (fn [query] {:name :orders/list :page {:address "/orders" :title nil :name :orders/list}
                                    :path-params {} :query query :query-errors nil :fragment nil :language nil})
               scrolls (atom [])
               stop    (catch-scrolls! scrolls)]
           (arrive! (page {:stage :coating}) :top)
           (after-ms 30
                     (fn []
                       (arrive! (page {:stage :curing}) :keep)
                       (after-ms 40
                                 (fn []
                                   (is (= {:orders/all 1 :orders/of-stage 2} @asked)
                                       "the page stays; what it still asks is kept, the new filter asked")
                                   (is (= {:stage :curing} (:query (sub [:groundwork-screens/page]))))
                                   (is (= [:top :keep] @scrolls) "scrolled as the routes told")
                                   (stop)
                                   (done))))))))

(deftest unsaved-changes-ask-before-leaving
  (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))
        answers (atom [])]
    (start-following! send-message! {} {} {})
    (is (true? (pages/may-leave? a-move)) "nothing held: leave")
    (rf/dispatch-sync [:groundwork-screens/hold {:ask-with :browser-confirm :text :batches/unsaved :args {:count 3}}])
    (with-redefs [pages/ask-person (fn [message] (swap! answers conj message) false)]
      (is (false? (pages/may-leave? a-move)) "held: the person is asked, and says stay"))
    (with-redefs [pages/ask-person (fn [message] (swap! answers conj message) true)]
      (is (true? (pages/may-leave? a-move)) "says leave"))
    (is (= ["batches/unsaved" "batches/unsaved"] @answers) "without :languages, the key's name")
    (with-redefs [pages/ask-person (fn [_] (throw (js/Error. "not asked")))]
      (is (true? (pages/may-leave? a-move)) "leaving let go: not asked again")
      (rf/dispatch-sync [:groundwork-screens/hold {:ask-with :browser-confirm :text :batches/unsaved :args {}}])
      (rf/dispatch-sync [:groundwork-screens/let-go])
      (is (true? (pages/may-leave? a-move)) "saved: let go"))
    (testing "a hold takes how to ask, a text's key and its args, not a ready-made text"
      (is (= :groundwork-screens/bad-hold (:type (thrown-data #(rf/dispatch-sync [:groundwork-screens/hold "Leave without saving?"])))))
      (is (= {:args ["missing required key"] :ask-with ["missing required key"]}
             (:errors (thrown-data #(rf/dispatch-sync [:groundwork-screens/hold {:text :batches/unsaved}]))))
          "how it asks and its args written out, {} for none")
      (is (= :groundwork-screens/bad-hold (:type (thrown-data #(rf/dispatch-sync [:groundwork-screens/hold {:ask-with :confirm :text :batches/unsaved :args {}}]))))
          ":browser-confirm or an event")
      (is (true? (pages/may-leave? a-move)) "nothing held by a refused hold"))))

(deftest unsaved-changes-ask-with-the-apps-dialog
  (async done
         (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))
               finished (atom [])]
           (start-following! send-message! {} {} {})
           (reset! heard [])
           (rf/dispatch-sync [:groundwork-screens/hold {:ask-with [:test/heard :ask-leave] :text :batches/unsaved :args {:count 3}}])
           (with-redefs [pages/ask-person (fn [_] (throw (js/Error. "the browser's confirm is not asked")))]
             (is (false? (pages/may-leave? a-move)) "held back: groundwork-screens stays where it is"))
           (after-ms 10
                     (fn []
                       (is (= [[:ask-leave {:move a-move :text :batches/unsaved :args {:count 3}}]] @heard)
                           "the app's event, with the move and the text's key and args, for its dialog")
                       (testing "Stay does nothing: still held"
                         (is (false? (pages/may-leave? a-move))))
                       (testing "Leave: let go, and the move finished as it would have gone"
                         (with-redefs [routes/finish-move! (fn [move] (swap! finished conj move))]
                           (rf/dispatch-sync [:groundwork-screens/leave-anyway a-move]))
                         (is (= [a-move] @finished))
                         (is (true? (pages/may-leave? a-move)) "let go: not asked again"))
                       (done))))))

(deftest the-unsaved-changes-text-is-in-the-language-shown-when-asked
  (async done
         (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))
               fetch    languages/fetch-catalog!
               catalogs {"en" {"batches/unsaved" "Leave {count} unsaved batches?"}
                         "de" {"batches/unsaved" "{count} ungespeicherte Chargen verlassen?"}}
               page     (fn [language] {:name :orders/list :page {:address "/orders" :title nil :name :orders/list}
                                        :path-params {} :query {} :query-errors nil :fragment nil :language language})
               asked    (atom [])]
           (set! languages/fetch-catalog! (fn [_ language] (js/Promise.resolve (get catalogs language))))
           (start-following! send-message! {:orders/list {:address "/orders" :title nil}} {:orders/list (fn [_] [])}
                             {:languages {:settings {:languages [{:code "en" :name "English"} {:code "de" :name "Deutsch"}] :default "en" :cookie-name nil :preview-languages []
                                                       :fallback-language "en" :catalogs-path "i18n"}
                                          :language-of-page "en"}})
           (rf/dispatch-sync [:groundwork-screens/hold {:ask-with :browser-confirm :text :batches/unsaved :args {:count 3}}])
           (with-redefs [pages/ask-person (fn [message] (swap! asked conj message) false)]
             (pages/may-leave? a-move))
           (after-ms 20
                     (fn []
                       (with-redefs [pages/ask-person (fn [message] (swap! asked conj message) false)]
                         (pages/may-leave? a-move)
                         (arrive! (page "de") :keep)
                         (after-ms 20
                                   (fn []
                                     (with-redefs [pages/ask-person (fn [message] (swap! asked conj message) false)]
                                       (pages/may-leave? a-move))
                                     (is (= ["batches/unsaved" "Leave 3 unsaved batches?" "3 ungespeicherte Chargen verlassen?"] @asked)
                                         "the key's name before a catalog is in, then each language's, the same hold")
                                     (rf/dispatch-sync [:groundwork-screens/let-go])
                                     (set! languages/fetch-catalog! fetch)
                                     (done)))))))))

(deftest a-page-loads-its-module-on-the-way-in
  (async done
         (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))
               loads    (atom [])
               scrolls  (atom [])
               stop     (catch-scrolls! scrolls)
               admin    {:admin/page {:address "/admin" :title nil :module "admin"}}
               _        (start-following! send-message! admin {:admin/page (fn [_] [])}
                                          {:load-module! (fn [module-name]
                                                           (swap! loads conj module-name)
                                                           (js/Promise. (fn [resolve _] (js/setTimeout resolve 20))))
                                           :placeholder  (fn [_ _] [:p "Loading…"])})
               page     {:name :admin/page :page {:address "/admin" :title nil :module "admin" :name :admin/page}
                         :path-params {} :query {} :query-errors nil :fragment nil :language nil}
               draw     (fn [page] [:h1 (str (:name page))])]
           (arrive! page :top)
           (is (= ["admin"] @loads) "loaded on the way in")
           (rf/clear-subscription-cache!)
           (is (= [page :loading] (rest (views/show-page draw))) "the placeholder meanwhile, with the page")
           (is (= [] @scrolls) "the scroll waits for the page")
           (after-ms 60
                     (fn []
                       (rf/clear-subscription-cache!)
                       (is (= [draw page] (views/show-page draw)) "then the page")
                       (is (= [:top] @scrolls) "scrolled once the page could be drawn")
                       (arrive! page :keep)
                       (is (= ["admin"] @loads) "loaded once")
                       (is (= [:top :keep] @scrolls) "and now at once")
                       (stop)
                       (done))))))

(deftest texts-in-the-pages-language
  (async done
         (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))
               fetched  (atom [])
               fetch    languages/fetch-catalog!
               catalogs {"en" {"orders.cart/add" "Add {count, plural, one {# item} other {# items}}" "orders.cart/title" "Cart"}
                         "de" {"orders.cart/add" "{count} Artikel hinzufügen"}}
               page     (fn [language] {:name :orders/list :page {:address "/orders" :title nil :name :orders/list}
                                        :path-params {} :query {} :query-errors nil :fragment nil :language language})]
           (set! languages/fetch-catalog! (fn [_ language]
                                             (swap! fetched conj language)
                                             (js/Promise. (fn [resolve _] (js/setTimeout #(resolve (get catalogs language)) 10)))))
           (start-following! send-message! {:orders/list {:address "/orders" :title nil}} {:orders/list (fn [_] [])}
                             {:languages {:settings {:languages [{:code "en" :name "English"} {:code "de" :name "Deutsch"}] :default "en" :cookie-name nil :preview-languages []
                                                       :fallback-language "en" :catalogs-path "i18n"}
                                          :language-of-page "en"}})
           (is (= ["en"] @fetched) "the page's language, which is the fallback too, fetched once")
           (is (nil? (drawn-tr :orders.cart/add {:count 2})) "nothing before its catalog is in")
           (is (false? (sub [:groundwork-screens/texts-ready?])))
           (after-ms 30
                     (fn []
                       (is (true? (sub [:groundwork-screens/texts-ready?])))
                       (is (= "Add 2 items" (drawn-tr :orders.cart/add {:count 2})))
                       (is (= {:type :groundwork-screens/tr-outside-a-view :key :orders.cart/add}
                              (thrown-data #(screens/tr :orders.cart/add {:count 2})))
                           "tr outside a view: refused, named")
                       (arrive! (page "de") :keep)
                       (is (= ["en" "de"] @fetched) "a page in another language fetches its catalog")
                       (is (= "Add 2 items" (drawn-tr :orders.cart/add {:count 2})) "the language shown before, while it comes")
                       (after-ms 30
                                 (fn []
                                   (is (= "2 Artikel hinzufügen" (drawn-tr :orders.cart/add {:count 2})) "swapped")
                                   (is (= "Cart" (drawn-tr :orders.cart/title {})) "missing in German: the fallback's")
                                   (is (= "orders.cart/gone" (drawn-tr :orders.cart/gone {})) "missing everywhere: its key")
                                   (arrive! (page "en") :keep)
                                   (is (= "Add 2 items" (drawn-tr :orders.cart/add {:count 2})) "back at once: it is in")
                                   (is (= ["en" "de"] @fetched))
                                   (set! languages/fetch-catalog! fetch)
                                   (done))))))))

(deftest a-view-draws-again-when-the-language-changes
  (async done
         (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))
               fetch    languages/fetch-catalog!
               catalogs {"en" {"orders.cart/title" "Cart"} "de" {"orders.cart/title" "Warenkorb"}}
               page     (fn [language] {:name :orders/list :page {:address "/orders" :title nil :name :orders/list}
                                        :path-params {} :query {} :query-errors nil :fragment nil :language language})
               drawn    (atom [])]
           (set! languages/fetch-catalog! (fn [_ language] (js/Promise.resolve (get catalogs language))))
           (start-following! send-message! {:orders/list {:address "/orders" :title nil}} {:orders/list (fn [_] [])}
                             {:languages {:settings {:languages [{:code "en" :name "English"} {:code "de" :name "Deutsch"}] :default "en" :cookie-name nil :preview-languages []
                                                       :fallback-language "en" :catalogs-path "i18n"}
                                          :language-of-page "en"}})
           (rf/clear-subscription-cache!)
           (let [view (ratom/make-reaction #(swap! drawn conj (screens/tr :orders.cart/title {})) :auto-run true)]
             @view
             (after-ms 20
                       (fn []
                         (ratom/flush!)
                         (arrive! (page "de") :keep)
                         (after-ms 20
                                   (fn []
                                     (ratom/flush!)
                                     (is (= [nil "Cart" "Warenkorb"] (dedupe @drawn))
                                         "nil before the catalog, then each language's, drawn again by itself")
                                     (ratom/dispose! view)
                                     (set! languages/fetch-catalog! fetch)
                                     (done)))))))))

(deftest tr-is-only-for-views
  (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))]
    (start! send-message! {})
    (rf/reg-event-fx :test/text-in-an-event (fn [_ _] {:db {:text (screens/tr :orders.cart/add {})}}))
    (is (= :groundwork-screens/tr-outside-a-view (:type (thrown-data #(rf/dispatch-sync [:test/text-in-an-event]))))
        "in an event handler")
    (is (= :groundwork-screens/tr-outside-a-view (:type (thrown-data #(screens/tr :orders.cart/add {}))))
        "in plain code")
    (is (= "orders.cart/add" (drawn-tr :orders.cart/add {})) "in a view")))

(deftest without-languages-a-text-is-its-key
  (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))]
    (start! send-message! {})
    (is (true? (sub [:groundwork-screens/texts-ready?])))
    (is (= "orders.cart/add" (drawn-tr :orders.cart/add {})))))

(deftest signed-out-is-told-once-with-the-page-to-return-to
  (async done
         (let [{out :signed-out :keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))
               _ (start! send-message! {:on-signed-out [:test/heard :to-login] :signed-out-reason :groundwork-access/signed-out})]
           (swap! rf-db/app-db assoc-in [:groundwork-screens :page] {:name :orders/order :path-params {:order-id "7"} :query {:tab :notes}})
           (reset! out #{:orders/one :shops/all :orders/move})
           (rf/dispatch-sync [:groundwork-screens/watch :order-page [[:orders/one {:order/id "7"}] [:shops/all {}]]])
           (rf/dispatch-sync [:groundwork-screens/send [:orders/move {:order/id "7"}] [:test/heard :moved] {:once-key (screens/make-once-key) :keep-alive? false}])
           (after-ms 40
                     (fn []
                       (is (= [[:to-login {:page :orders/order :params {:order-id "7"} :query {:tab :notes}}]]
                              (filter #(= :to-login (first %)) @heard))
                           "two questions and a write refused signed out: told once, with the page")
                       (is (= {:status :error :error signed-out} (sub [:groundwork-screens/answer [:orders/one {:order/id "7"}]]))
                           "the answers stay refusals")
                       (is (= [[:moved {:status :error :error signed-out}]] (filter #(= :moved (first %)) @heard)))
                       (done))))))

(deftest signed-out-needs-its-reason
  (reset! rf-db/app-db {})
  (let [{:keys [send-message!]} (make-stand-in-server {} (fn [_ n] n))]
    (is (= {:type :groundwork-screens/bad-settings :errors {:signed-out-reason ["the :on-signed-out event needs the reason it is dispatched for"]}}
           (thrown-data #(start! send-message! {:on-signed-out [:test/heard :to-login]}))))
    (is (= {:type :groundwork-screens/bad-settings :errors {:signed-out-reason ["no :on-signed-out: nil"]}}
           (thrown-data #(start! send-message! {:signed-out-reason :groundwork-access/signed-out}))))))

(deftest only-no-answer-is-sent-again
  (is (true? (groundwork-screens.answers/is-no-answer? no-answer)))
  (is (false? (groundwork-screens.answers/is-no-answer? not-found)))
  (is (false? (groundwork-screens.answers/is-no-answer? {:moved 1}))))
