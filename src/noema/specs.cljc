(ns noema.specs
  "clojure.spec for noema entity/edge/vertex/registry shapes."
  (:require [clojure.spec.alpha :as s]))

;; --- vertex ids ------------------------------------------------------------

(s/def :noema.vertex.kind/fn #{:noema.vertex.kind/fn})
(s/def :noema.vertex.kind/data #{:noema.vertex.kind/data})
(s/def :noema.vertex.kind/tag #{:noema.vertex.kind/tag})

(s/def :noema.vertex/id
  (s/and (s/tuple #{:noema.vertex.kind/fn
                    :noema.vertex.kind/data
                    :noema.vertex.kind/tag}
                  (some-fn keyword? uuid?))
         (fn [[kind id]] (or (= kind :noema.vertex.kind/fn) (keyword? id)))))

;; --- entity ----------------------------------------------------------------

(s/def :noema.entity/id (some-fn uuid? keyword?))
(s/def :noema.entity/key keyword?)
(s/def :noema.entity/type keyword?)
(s/def :noema.entity/tags (s/coll-of keyword? :kind set?))
(s/def :noema.entity/docs string?)
(s/def :noema.entity/context (s/coll-of keyword? :kind vector?))
(s/def :noema.entity/response (s/coll-of keyword? :kind vector?))
(s/def :noema.entity/deps (s/coll-of :noema.entity/id :kind set?))
;; Var on JVM; leave open for host-specific checks
(s/def :noema.entity/impl any?)

(s/def :noema/entity
  (s/and
   (s/keys :req [:noema.entity/id :noema.entity/type]
           :opt [:noema.entity/key
                 :noema.entity/tags
                 :noema.entity/docs
                 :noema.entity/context
                 :noema.entity/response
                 :noema.entity/deps
                 :noema.entity/impl])
   (fn [{:noema.entity/keys [id type]}]
     (or (uuid? id) (= type :noema.type/execution-function)))))

;; --- edge ------------------------------------------------------------------

(s/def :noema.edge.label/depends-on #{:noema.edge.label/depends-on})
(s/def :noema.edge.label/consumes #{:noema.edge.label/consumes})
(s/def :noema.edge.label/produces #{:noema.edge.label/produces})
(s/def :noema.edge.label/tagged #{:noema.edge.label/tagged})

(s/def :noema.edge/label
  #{:noema.edge.label/depends-on
    :noema.edge.label/consumes
    :noema.edge.label/produces
    :noema.edge.label/tagged})

(s/def :noema.edge/from :noema.vertex/id)
(s/def :noema.edge/to :noema.vertex/id)
(s/def :noema.edge/attrs map?)

(s/def :noema/edge
  (s/keys :req [:noema.edge/from
                :noema.edge/to
                :noema.edge/label]
          :opt [:noema.edge/attrs]))

;; --- registry / graph bags -------------------------------------------------

(s/def :noema.registry/entities
  (s/map-of :noema.entity/id :noema/entity))

(s/def :noema.registry/tag->ids
  (s/map-of keyword? (s/coll-of :noema.entity/id :kind set?)))

(s/def :noema.registry/type->ids
  (s/map-of :noema.entity/type (s/coll-of :noema.entity/id :kind set?)))

(s/def :noema.registry/key->type->ids
  (s/map-of :noema.entity/key :noema.registry/type->ids))

(s/def :noema/registry
  (s/keys :req [:noema.registry/entities
                :noema.registry/tag->ids
                :noema.registry/type->ids
                :noema.registry/key->type->ids]))

(s/def :noema.graph/vertices
  (s/map-of :noema.vertex/id map?))

(s/def :noema.graph/edges
  (s/map-of any? :noema/edge))

(s/def :noema/graph
  (s/keys :req [:noema.graph/vertices
                :noema.graph/edges
                :noema.graph/out
                :noema.graph/in]))
