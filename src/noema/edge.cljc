(ns noema.edge
  "Map-shaped edge helpers. Humans edit entity fields; the graph builder emits edges."
  (:require [clojure.spec.alpha :as s]
            [noema.specs :as specs]))

(defn edge-key
  "Stable index key derived from label+from+to (not hand-edited)."
  [{:keys [label from to]}]
  [label from to])

(defn make-edge
  ([from to label]
   (make-edge from to label nil))
  ([from to label attrs]
   (cond-> {:from from
            :to to
            :label label}
     attrs (assoc :attrs attrs))))

(defn valid-edge?
  [e]
  (s/valid? ::specs/edge e))

(defn explain-edge
  [e]
  (specs/explain ::specs/edge e))

(defn fn-vertex [entity-id]
  [:fn entity-id])

(defn data-vertex [k]
  [:data k])

(defn tag-vertex [t]
  [:tag t])
