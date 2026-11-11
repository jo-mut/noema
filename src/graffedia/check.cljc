(ns graffedia.check
  "Static checker: EDN entities + source forms with :graffedia.source/id (no eval)."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [clojure.spec.alpha :as s]
            [graffedia.specs]
            #?(:clj [clojure.java.io :as io])))

(defn- slurp-path
  [path]
  #?(:clj
     (cond
       (io/resource path) (slurp (io/resource path))
       (.exists (io/file path)) (slurp (io/file path))
       :else (throw (ex-info "EDN/source not found" {:path path})))
     :cljs
     (throw (ex-info "check file IO is CLJ/bb only" {:path path}))))

(defn- read-edn [path]
  (edn/read-string (slurp-path path)))

(defn- entity-results
  [data path]
  (if-not (vector? data)
    [{:graffedia.check/error :bad-edn-shape :path path}]
    (into []
          (map-indexed
           (fn [i e]
             (if (s/valid? :graffedia/entity e)
               {:ok true :id (:graffedia.entity/id e) :entity e}
               {:graffedia.check/error :invalid-entity
                :path path
                :index i
                :explain (s/explain-data :graffedia/entity e)
                :entity e})))
          data)))

(defn- form->source-id
  "Extract :graffedia.source/id from a defn form.
  Reader meta `^{…}` on the name lands on the symbol's metadata."
  [form]
  (when (and (seq? form) ('#{defn defn-} (first form)))
    (let [name-sym (first (filter symbol? (rest form)))]
      (or (:graffedia.source/id (meta name-sym))
          (when-let [attr (first (filter map? (rest form)))]
            (:graffedia.source/id attr))))))

(defn- read-forms
  [path]
  #?(:clj
     (with-open [r (java.io.PushbackReader. (io/reader path))]
       (binding [*read-eval* false]
         (loop [acc []]
           (let [form (read r false ::eof)]
             (if (= form ::eof)
               acc
               (recur (conj acc form)))))))
     :cljs
     []))

(defn source-ids-in-file
  [path]
  (into []
        (keep (fn [form]
                (when-let [id (form->source-id form)]
                  {:id id :path path})))
        (read-forms path)))

(defn check-paths
  "Compare EDN entity ids to source/id occurrences.
  `source-paths` may be empty — then only EDN validity is checked."
  [edn-paths source-paths]
  (let [edn-results (mapcat (fn [p] (entity-results (read-edn p) p)) edn-paths)
        errors (filterv :graffedia.check/error edn-results)
        entities (into [] (comp (filter :ok) (map :entity)) edn-results)
        edn-ids (into #{} (map :graffedia.entity/id) entities)
        src (mapcat source-ids-in-file source-paths)
        src-ids (into #{} (map :id) src)
        missing-src (when (seq source-paths) (set/difference edn-ids src-ids))
        orphan-src (when (seq source-paths) (set/difference src-ids edn-ids))
        dup-edn (->> entities
                     (map :graffedia.entity/id)
                     frequencies
                     (filter (fn [[_ n]] (> n 1)))
                     (map first)
                     set)
        errors (cond-> errors
                 (seq missing-src)
                 (conj {:graffedia.check/error :entity-without-source
                        :ids missing-src})
                 (seq orphan-src)
                 (conj {:graffedia.check/error :source-without-entity
                        :ids orphan-src})
                 (seq dup-edn)
                 (conj {:graffedia.check/error :duplicate-entity-ids
                        :ids dup-edn}))]
    {:graffedia.check/entities entities
     :graffedia.check/sources (vec src)
     :graffedia.check/errors errors}))
