(ns groundwork-screens.live-store
  "groundwork-live-updates's question store as groundwork-screens's five functions
   (groundwork-screens.settings/store-shape), for the tests: groundwork's own start wraps it the
   same way."
  (:require [groundwork-live-updates.api :as live-updates]))

(defn of
  "The five functions over store, groundwork-live-updates's question store."
  [store]
  {:watch!      (fn [question on-answer] (live-updates/watch-question! store question on-answer))
   :ask-again!  (fn [question] (live-updates/ask-question-again! store question))
   :changed!    (fn [tables]
                  (if (= :any tables)
                    (live-updates/hear-missed-changes! store)
                    (doseq [table tables] (live-updates/hear-changed-table! store table))))
   :asking?     (fn [question] (live-updates/is-question-being-asked? store question))
   :kept-answer (fn [question] (live-updates/find-kept-answer store question))})
