(ns noema.rules
  "Categorical select + when/then on entity metadata (not dispatch-by-tag)."
  (:require [clojure.set :as set]
            [noema.registry :as reg]))

(defn- ids-for-tags
  [registry tags]
  (if (seq tags)
    (apply set/intersection
           (map (fn [t]
                  (get-in registry [:tag->ids t] #{}))
                tags))
    (set (keys (:entities registry)))))

(defn- ids-for-any
  [registry tags]
  (reduce set/union #{}
          (map (fn [t]
                 (get-in registry [:tag->ids t] #{}))
               tags)))

(defn select-entities
  "Set algebra over the tag index.
  `:all`  — intersection (default universe = all entities if empty)
  `:any`  — union
  `:none` — difference"
  [registry select]
  (let [all-ids (set (keys (:entities registry)))
        base (if-let [alls (:all select)]
               (ids-for-tags registry alls)
               (if-let [anys (:any select)]
                 (ids-for-any registry anys)
                 all-ids))
        none (:none select)
        ids (if (seq none)
              (set/difference base (ids-for-any registry none))
              base)]
    (mapv #(reg/entity registry %) ids)))

(defn apply-rules!
  "For each rule, select entities, run :when, then :then. Side effects only in :then."
  [registry rules]
  (doseq [rule rules
          e (select-entities registry (:select rule))
          :when (let [w (:when rule)]
                  (if w (w e) true))]
    (when-let [then (:then rule)]
      (then e)))
  registry)
