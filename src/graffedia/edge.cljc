(ns graffedia.edge
  "Map-shaped edge helpers. Humans edit entity fields; the graph builder emits edges."
  (:require [clojure.spec.alpha :as s]
            [graffedia.specs]))

(defn edge-key
  "Stable index key derived from label+from+to (not hand-edited)."
  [{:graffedia.edge/keys [label from to]}]
  [label from to])

(defn make-edge
  ([from to label]
   (make-edge from to label nil))
  ([from to label attrs]
   (cond-> {:graffedia.edge/from from
            :graffedia.edge/to to
            :graffedia.edge/label label}
     attrs (assoc :graffedia.edge/attrs attrs))))

(defn valid-edge?
  [e]
  (s/valid? :graffedia/edge e))

(defn explain-edge
  [e]
  (s/explain-data :graffedia/edge e))

(defn fn-vertex [entity-id]
  [:graffedia.vertex.kind/fn entity-id])

(defn data-vertex [k]
  [:graffedia.vertex.kind/data k])

(defn tag-vertex [t]
  [:graffedia.vertex.kind/tag t])
