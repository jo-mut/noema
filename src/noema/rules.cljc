(ns noema.rules
  "Categorical select + when/then on entity metadata (not dispatch-by-tag)."
  (:require [clojure.set :as set]
            [noema.registry :as reg]))

(defn- ids-for-tags
  [registry tags]
  (if (seq tags)
    (apply set/intersection
           (map (fn [t]
                  (get-in registry [:noema.registry/tag->ids t] #{}))
                tags))
    (set (keys (:noema.registry/entities registry)))))

(defn- ids-for-any
  [registry tags]
  (reduce set/union #{}
          (map (fn [t]
                 (get-in registry [:noema.registry/tag->ids t] #{}))
               tags)))

(defn select-entities
  "Set algebra over the tag index.
  `:noema.rule.select/all`  — intersection (default universe = all entities if empty)
  `:noema.rule.select/any`  — union
  `:noema.rule.select/none` — difference"
  [registry select]
  (let [all-ids (set (keys (:noema.registry/entities registry)))
        base (if-let [alls (:noema.rule.select/all select)]
               (ids-for-tags registry alls)
               (if-let [anys (:noema.rule.select/any select)]
                 (ids-for-any registry anys)
                 all-ids))
        none (:noema.rule.select/none select)
        ids (if (seq none)
              (set/difference base (ids-for-any registry none))
              base)]
    (mapv #(reg/entity registry %) ids)))

(defn apply-rules!
  "For each rule, select entities, run :when, then :then. Side effects only in :then."
  [registry rules]
  (doseq [rule rules
          e (select-entities registry (:noema.rule/select rule))
          :when (let [w (:noema.rule/when rule)]
                  (if w (w e) true))]
    (when-let [then (:noema.rule/then rule)]
      (then e)))
  registry)
