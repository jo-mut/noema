(ns noema.edge
  "Map-shaped edge helpers. Humans edit entity fields; the graph builder emits edges."
  (:require [clojure.spec.alpha :as s]
            [noema.specs]))

(defn edge-key
  "Stable index key derived from label+from+to (not hand-edited)."
  [{:noema.edge/keys [label from to]}]
  [label from to])

(defn make-edge
  ([from to label]
   (make-edge from to label nil))
  ([from to label attrs]
   (cond-> {:noema.edge/from from
            :noema.edge/to to
            :noema.edge/label label}
     attrs (assoc :noema.edge/attrs attrs))))

(defn valid-edge?
  [e]
  (s/valid? :noema/edge e))

(defn explain-edge
  [e]
  (s/explain-data :noema/edge e))

(defn fn-vertex [entity-id]
  [:noema.vertex.kind/fn entity-id])

(defn data-vertex [k]
  [:noema.vertex.kind/data k])

(defn tag-vertex [t]
  [:noema.vertex.kind/tag t])
