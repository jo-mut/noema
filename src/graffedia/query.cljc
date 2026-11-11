(ns graffedia.query
  "Algorithms over G — no side effects."
  (:require [graffedia.edge :as edge]
            [graffedia.registry :as reg]))

(defn producers-of
  "Fn entity ids that :produces data key k."
  [g k]
  (let [dv (edge/data-vertex k)
        froms (get-in g [:graffedia.graph/in dv :graffedia.edge.label/produces] #{})]
    (into #{} (map second) froms)))

(defn consumers-of
  "Fn entity ids that :consumes data key k."
  [g k]
  (let [dv (edge/data-vertex k)
        froms (get-in g [:graffedia.graph/in dv :graffedia.edge.label/consumes] #{})]
    (into #{} (map second) froms)))

(defn tagged
  "Entity maps bearing tag (via registry index)."
  ([registry tag]
   (reg/tagged registry tag))
  ([registry _g tag]
   (reg/tagged registry tag)))

(defn neighbors-out
  [g vid label]
  (get-in g [:graffedia.graph/out vid label] #{}))

(defn neighbors-in
  [g vid label]
  (get-in g [:graffedia.graph/in vid label] #{}))

(defn- set-difference [a b]
  (reduce disj a b))

(defn reachable
  "BFS from `start` following `label` in `direction` (:out or :in). Includes start."
  [g start label direction]
  (let [step (case direction
               :out #(neighbors-out g % label)
               :in  #(neighbors-in g % label))]
    (loop [front #{start}
           seen #{}]
      (if (empty? front)
        seen
        (let [seen' (into seen front)
              nxt (set-difference (->> front (mapcat step) set) seen')]
          (recur nxt seen'))))))

(defn blast-radius
  "Fn entity-ids that depend (transitively, inbound :depends-on) on `entity-id`."
  [g entity-id]
  (let [start (edge/fn-vertex entity-id)
        verts (reachable g start :graffedia.edge.label/depends-on :in)]
    (into #{}
          (comp (filter #(= :graffedia.vertex.kind/fn (first %)))
                (map second)
                (remove #{entity-id}))
          verts)))
