(ns graffedia.rules
  "Categorical select + when/then on entity metadata (not dispatch-by-tag)."
  (:require [clojure.set :as set]
            [graffedia.registry :as reg]))

(defn- ids-for-tags
  [registry tags]
  (if (seq tags)
    (apply set/intersection
           (map (fn [t]
                  (get-in registry [:graffedia.registry/tag->ids t] #{}))
                tags))
    (set (keys (:graffedia.registry/entities registry)))))

(defn- ids-for-any
  [registry tags]
  (reduce set/union #{}
          (map (fn [t]
                 (get-in registry [:graffedia.registry/tag->ids t] #{}))
               tags)))

(defn select-entities
  "Set algebra over the tag index.
  `:graffedia.rule.select/all`  — intersection (default universe = all entities if empty)
  `:graffedia.rule.select/any`  — union
  `:graffedia.rule.select/none` — difference"
  [registry select]
  (let [all-ids (set (keys (:graffedia.registry/entities registry)))
        base (if-let [alls (:graffedia.rule.select/all select)]
               (ids-for-tags registry alls)
               (if-let [anys (:graffedia.rule.select/any select)]
                 (ids-for-any registry anys)
                 all-ids))
        none (:graffedia.rule.select/none select)
        ids (if (seq none)
              (set/difference base (ids-for-any registry none))
              base)]
    (mapv #(reg/entity registry %) ids)))

(defn apply-rules!
  "For each rule, select entities, run :when, then :then. Side effects only in :then."
  [registry rules]
  (doseq [rule rules
          e (select-entities registry (:graffedia.rule/select rule))
          :when (let [w (:graffedia.rule/when rule)]
                  (if w (w e) true))]
    (when-let [then (:graffedia.rule/then rule)]
      (then e)))
  registry)
