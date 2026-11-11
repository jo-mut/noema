(ns graffedia.specs
  "clojure.spec for graffedia entity/edge/vertex/registry shapes."
  (:require [clojure.spec.alpha :as s]))

;; --- vertex ids ------------------------------------------------------------

(s/def :graffedia.vertex.kind/fn #{:graffedia.vertex.kind/fn})
(s/def :graffedia.vertex.kind/data #{:graffedia.vertex.kind/data})
(s/def :graffedia.vertex.kind/tag #{:graffedia.vertex.kind/tag})

(s/def :graffedia.vertex/id
  (s/tuple #{:graffedia.vertex.kind/fn
             :graffedia.vertex.kind/data
             :graffedia.vertex.kind/tag}
           keyword?))

;; --- entity ----------------------------------------------------------------

(s/def :graffedia.entity/id keyword?)
(s/def :graffedia.entity/type #{:graffedia.type/execution-function})
(s/def :graffedia.entity/tags (s/coll-of keyword? :kind set?))
(s/def :graffedia.entity/docs string?)
(s/def :graffedia.entity/context (s/coll-of keyword? :kind vector?))
(s/def :graffedia.entity/response (s/coll-of keyword? :kind vector?))
(s/def :graffedia.entity/deps (s/coll-of keyword? :kind set?))
;; Var on JVM; leave open for host-specific checks
(s/def :graffedia.entity/impl any?)

(s/def :graffedia/entity
  (s/keys :req [:graffedia.entity/id
                :graffedia.entity/type]
          :opt [:graffedia.entity/tags
                :graffedia.entity/docs
                :graffedia.entity/context
                :graffedia.entity/response
                :graffedia.entity/deps
                :graffedia.entity/impl]))

;; --- edge ------------------------------------------------------------------

(s/def :graffedia.edge.label/depends-on #{:graffedia.edge.label/depends-on})
(s/def :graffedia.edge.label/consumes #{:graffedia.edge.label/consumes})
(s/def :graffedia.edge.label/produces #{:graffedia.edge.label/produces})
(s/def :graffedia.edge.label/tagged #{:graffedia.edge.label/tagged})

(s/def :graffedia.edge/label
  #{:graffedia.edge.label/depends-on
    :graffedia.edge.label/consumes
    :graffedia.edge.label/produces
    :graffedia.edge.label/tagged})

(s/def :graffedia.edge/from :graffedia.vertex/id)
(s/def :graffedia.edge/to :graffedia.vertex/id)
(s/def :graffedia.edge/attrs map?)

(s/def :graffedia/edge
  (s/keys :req [:graffedia.edge/from
                :graffedia.edge/to
                :graffedia.edge/label]
          :opt [:graffedia.edge/attrs]))

;; --- registry / graph bags -------------------------------------------------

(s/def :graffedia.registry/entities
  (s/map-of :graffedia.entity/id :graffedia/entity))

(s/def :graffedia.registry/tag->ids
  (s/map-of keyword? (s/coll-of :graffedia.entity/id :kind set?)))

(s/def :graffedia/registry
  (s/keys :req [:graffedia.registry/entities
                :graffedia.registry/tag->ids]))

(s/def :graffedia.graph/vertices
  (s/map-of :graffedia.vertex/id map?))

(s/def :graffedia.graph/edges
  (s/map-of any? :graffedia/edge))

(s/def :graffedia/graph
  (s/keys :req [:graffedia.graph/vertices
                :graffedia.graph/edges
                :graffedia.graph/out
                :graffedia.graph/in]))
