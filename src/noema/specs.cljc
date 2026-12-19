(ns noema.specs
  "Spec names are internal. All data maps use unqualified keys."
  (:require [clojure.spec.alpha :as s]
            [noema.version :as version]))

;; Entities use UUIDs for identity and simple keywords for local references.
(s/def ::id uuid?)
(s/def ::name simple-keyword?)
(s/def ::type simple-keyword?)
(s/def ::tags (s/coll-of simple-keyword? :kind set?))
(s/def ::docs string?)
(s/def ::context (s/coll-of simple-keyword? :kind vector?))
(s/def ::response (s/coll-of simple-keyword? :kind vector?))
(s/def ::ref-id (some-fn simple-keyword? uuid?))
(s/def ::deps (s/coll-of ::ref-id :kind set?))

(s/def ::version version/valid?)
(s/def ::revision nat-int?)
(s/def ::versioning #{:version :revision :none})

(s/def ::entity
  (s/and (s/keys :req-un [::id ::type]
                 :opt-un [::name ::tags ::docs ::version ::revision])
         #(not (and (:version %) (:revision %)))
         #(every? simple-keyword? (keys %))))

(s/def ::implementation
  (s/and map?
         #(every? #{:id :version} (keys %))
         #(or (:id %) (:version %))
         #(or (not (contains? % :id)) (simple-keyword? (:id %)) (uuid? (:id %)))
         #(or (not (contains? % :version)) (version/valid? (:version %)))))
(s/def ::execution-function (s/keys :opt-un [::context ::response ::deps ::implementation]))

(defn- function? [value]
  (or (fn? value)
      #?(:clj (and (var? value) (bound? value) (fn? @value) (not (:macro (meta value))))
         :cljs false)))

(s/def ::schema (some-fn function? s/spec?))
(s/def ::invoke function?)
(s/def ::type-definition
  (s/and (s/keys :req-un [::name] :opt-un [::schema ::invoke ::versioning])
         #(every? simple-keyword? (keys %))))
(s/def ::types (s/map-of ::name ::type-definition))

(s/def ::entities (s/map-of ::id ::entity))
(s/def ::versions (s/map-of ::id (s/map-of ::version ::entity)))
(s/def ::ids (s/coll-of ::id :kind set?))
(s/def ::tag->ids (s/map-of simple-keyword? ::ids))
(s/def ::type->ids (s/map-of ::type ::ids))
(s/def ::name->type->ids (s/map-of ::name ::type->ids))

(s/def ::registry
  (s/keys :req-un [::types ::entities ::versions ::tag->ids ::type->ids ::name->type->ids]))

;; A dependency may still refer to a missing function by name.
(s/def ::vertex-id
  (s/and (s/tuple #{:fn :data :tag} ::ref-id)
         (fn [[kind id]] (or (= kind :fn) (simple-keyword? id)))))

(s/def ::label #{:depends-on :consumes :produces :tagged})
(s/def ::from ::vertex-id)
(s/def ::to ::vertex-id)
(s/def ::attrs map?)
(s/def ::edge
  (s/keys :req-un [::from ::to ::label] :opt-un [::attrs]))

(s/def ::vertices (s/map-of ::vertex-id map?))
(s/def ::edges (s/map-of any? ::edge))
(s/def ::out map?)
(s/def ::in map?)
(s/def ::graph
  (s/keys :req-un [::vertices ::edges ::out ::in]))

(defn explain
  "Return validation problems without leaking internal spec names into data maps."
  [spec value]
  (when-let [problems (::s/problems (s/explain-data spec value))]
    (mapv #(select-keys % [:in :pred :val :reason]) problems)))
