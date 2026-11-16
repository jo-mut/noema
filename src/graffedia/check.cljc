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

(defn expand-deps
  "Transitive closure of :graffedia.entity/deps starting from `root-id`.

  This is the declared dependency expansion you need to understand before
  evaluation — every entity that must exist for `root-id`'s closure to be
  complete. It does **not** mean those deps are auto-invoked; `exec` still
  only runs what the impl (or caller) explicitly `(exec …)`s.

  Returns {:graffedia.check/direct … :graffedia.check/expanded … :graffedia.check/missing …}
  where `missing` are ids referenced in the closure but absent from `id->deps`."
  [id->deps root-id]
  (let [direct (set (get id->deps root-id #{}))]
    (loop [front direct
           seen #{}]
      (if (empty? front)
        (let [expanded seen
              missing (into #{}
                            (filter #(not (contains? id->deps %)))
                            expanded)]
          {:graffedia.check/direct direct
           :graffedia.check/expanded expanded
           :graffedia.check/missing missing})
        (let [id (first front)
              front (disj front id)]
          (if (contains? seen id)
            (recur front seen)
            (let [kids (set (get id->deps id #{}))
                  ;; unknown ids still count as expanded leaves
                  known-kids (set/intersection kids (set (keys id->deps)))
                  unknown-kids (set/difference kids (set (keys id->deps)))]
              (recur (into front known-kids)
                     (into seen (conj unknown-kids id))))))))))

(defn- dep-expansions
  [entities]
  (let [id->deps (into {}
                       (map (fn [e]
                              [(:graffedia.entity/id e)
                               (set (:graffedia.entity/deps e))]))
                       entities)]
    (into (sorted-map)
          (map (fn [e]
                 (let [id (:graffedia.entity/id e)]
                   [id (expand-deps id->deps id)])))
          entities)))

(defn check-paths
  "Compare EDN entity ids to source/id occurrences, and report transitive
  dep expansion per entity (declared closure + missing deps).
  `source-paths` may be empty — then source matching is skipped."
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
        expansions (dep-expansions entities)
        missing-deps (into {}
                           (keep (fn [[id {:graffedia.check/keys [missing]}]]
                                   (when (seq missing) [id missing])))
                           expansions)
        errors (cond-> errors
                 (seq missing-src)
                 (conj {:graffedia.check/error :entity-without-source
                        :ids missing-src})
                 (seq orphan-src)
                 (conj {:graffedia.check/error :source-without-entity
                        :ids orphan-src})
                 (seq dup-edn)
                 (conj {:graffedia.check/error :duplicate-entity-ids
                        :ids dup-edn})
                 (seq missing-deps)
                 (conj {:graffedia.check/error :missing-deps
                        :graffedia.check/by-entity missing-deps}))
        ;; Each entity carries its dep expansion inline — the "fully expanded
        ;; registry" view for humans and tooling (still not auto-exec).
        expanded-entities
        (mapv (fn [e]
                (merge e (get expansions (:graffedia.entity/id e)
                              {:graffedia.check/direct #{}
                               :graffedia.check/expanded #{}
                               :graffedia.check/missing #{}})))
              entities)]
    {:graffedia.check/entities expanded-entities
     :graffedia.check/sources (vec src)
     :graffedia.check/dep-expansion expansions
     :graffedia.check/errors errors}))

