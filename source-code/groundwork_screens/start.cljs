(ns groundwork-screens.start
  "The starts, each its own settings (groundwork-screens.settings), so an app starts only the parts
   it uses:
   - :groundwork-screens/start-answers (first, always): the store and the sends; keeps them in the
     db under :groundwork-screens :started. A second one lets go of everything the first one
     watched.
   - :groundwork-screens/start-can-i: has the owner :groundwork-screens/start-can-i watch the
     :actions-question, whose answer says what the person may do.
   - :groundwork-screens/start-texts: fetches the first catalogs (groundwork-screens.texts).
   - :groundwork-screens/start-pages: follows the address bar and shows its pages.
   - :groundwork-screens/start-keys: listens to the keyboard for the app's shortcuts
     (groundwork-screens.keys).
   Each after start-answers throws :groundwork-screens/not-started when it hasn't run."
  (:require
   [groundwork-screens.answers :as answers]
   [groundwork-screens.keys :as shortcuts]
   [groundwork-screens.settings :as settings]
   [groundwork-screens.texts :as texts]
   [re-frame.core :as rf]))

(rf/reg-event-fx :groundwork-screens/start-answers
                 (fn [{:keys [db]} [_ answers-settings]]
                   (let [started (assoc (settings/check-answers-settings answers-settings) :stops (atom {}))
                         before  (get-in db [:groundwork-screens :started])]
                     ;; the holds keep counting: an answer queued from the first start's holds is told of none of these
                     {:db (assoc db :groundwork-screens {:started started :answers {} :waiting {} :page nil
                                                         :last-hold (get-in db [:groundwork-screens :last-hold] 0)})
                      :fx (cond-> [] before (conj [:groundwork-screens/-unwatch-all before]))})))

(defn- started-screens
  "The groundwork-screens part of db, with settings (checked by check) added to what start-answers
   kept; throws when start-answers hasn't run, before looking at the settings."
  [db start check settings]
  (let [screens (:groundwork-screens db)]
    (when-not (:started screens)
      (throw (ex-info (str start " before :groundwork-screens/start-answers: the answers start first")
                      {:type :groundwork-screens/not-started :start start})))
    (update screens :started merge (check settings))))

(rf/reg-event-fx :groundwork-screens/start-can-i
                 (fn [{:keys [db]} [_ can-i-settings]]
                   (let [screens (started-screens db :groundwork-screens/start-can-i settings/check-can-i-settings can-i-settings)
                         {:keys [actions-question]} (:started screens)
                         [screens to-watch] (if actions-question
                                              (answers/add-owner screens :groundwork-screens/start-can-i [actions-question])
                                              [screens []])]
                     {:db (assoc db :groundwork-screens screens)
                      :fx (answers/watching-effects screens to-watch [])})))

(rf/reg-event-fx :groundwork-screens/start-texts
                 (fn [{:keys [db]} [_ texts-settings]]
                   (let [screens (started-screens db :groundwork-screens/start-texts settings/check-texts-settings texts-settings)
                         [screens fetch-fx] (texts/start-texts screens)]
                     {:db (assoc db :groundwork-screens screens) :fx fetch-fx})))

(rf/reg-event-fx :groundwork-screens/start-pages
                 (fn [{:keys [db]} [_ pages-settings]]
                   (let [screens (started-screens db :groundwork-screens/start-pages settings/check-pages-settings pages-settings)]
                     {:db (assoc db :groundwork-screens screens)
                      :fx [[:groundwork-screens/-follow-address (select-keys (:started screens) [:pages :query-shapes-of-pages :languages])]]})))

(rf/reg-event-fx :groundwork-screens/start-keys
                 (fn [{:keys [db]} [_ keys-settings]]
                   (let [screens (started-screens db :groundwork-screens/start-keys settings/check-keys-settings keys-settings)]
                     {:db (assoc db :groundwork-screens (shortcuts/start-keys screens))
                      :fx [[:groundwork-screens/-listen-to-keys (get-in screens [:started :platform])]]})))
