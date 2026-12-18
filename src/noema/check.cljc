(ns noema.check
  "Static checker: EDN entities + source forms with :noema.source/id (no eval)."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [clojure.spec.alpha :as s]
            [noema.registry :as reg]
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
    [{:noema.check/error :bad-edn-shape :path path}]
    (into []
          (map-indexed
           (fn [i e]
             (if (s/valid? :noema/entity e)
               {:ok true :id (:noema.entity/id e) :entity e}
               {:noema.check/error :invalid-entity
                :path path
                :index i
                :explain (s/explain-data :noema/entity e)
                :entity e})))
          (map reg/normalize-entity data))))

(defn- form->source-id
  "Extract :noema.source/id from a defn form.
  Reader meta `^{…}` on the name lands on the symbol's metadata."
  [form]
  (when (and (seq? form) ('#{defn defn-} (first form)))
    (let [name-sym (first (filter symbol? (rest form)))]
      (or (:noema.source/id (meta name-sym))
          (when-let [attr (first (filter map? (rest form)))]
            (:noema.source/id attr))))))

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
  "Transitive closure of :noema.entity/deps starting from `root-id`.

  This is the declared dependency expansion you need to understand before
  evaluation — every entity that must exist for `root-id`'s closure to be
  complete. It does **not** mean those deps are auto-invoked; `exec` still
  only runs what the impl (or caller) explicitly `(exec …)`s.

  Returns {:noema.check/direct … :noema.check/expanded … :noema.check/missing …}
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
          {:noema.check/direct direct
           :noema.check/expanded expanded
           :noema.check/missing missing})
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
  [entities resolve-ref]
  (let [id->deps (into {}
                       (map (fn [e]
                              [(:noema.entity/id e)
                               (into #{} (map resolve-ref) (:noema.entity/deps e))]))
                       entities)]
    (into {}
          (map (fn [e]
                 (let [id (:noema.entity/id e)]
                   [id (expand-deps id->deps id)])))
          entities)))

(defn- duplicates [refs]
  (into #{} (keep (fn [[k n]] (when (> n 1) k))) (frequencies refs)))

(defn check-paths
  "Compare EDN function IDs and keys to source/id occurrences, and report transitive
  dep expansion per entity (declared closure + missing deps).
  `source-paths` may be empty — then source matching is skipped."
  [edn-paths source-paths]
  (let [edn-results (mapcat (fn [p] (entity-results (read-edn p) p)) edn-paths)
        errors (filterv :noema.check/error edn-results)
        entities (into [] (comp (filter :ok) (map :entity)) edn-results)
        ids (map :noema.entity/id entities)
        dup-edn (duplicates ids)
        keyed (filter :noema.entity/key entities)
        pairs (map (juxt :noema.entity/type :noema.entity/key) keyed)
        reserved (set/intersection (set ids) (set (map second pairs)))
        dup-keys (into reserved (map second) (duplicates pairs))
        registry (when-not (or (seq dup-edn) (seq dup-keys))
                   (reg/entities->registry entities))
        resolve-ref #(reg/resolve-id registry :noema.type/execution-function %)
        edn-ids (get-in registry [:noema.registry/type->ids :noema.type/execution-function] #{})
        src (mapcat source-ids-in-file source-paths)
        refs (map (comp resolve-ref :id) src)
        dup-src (duplicates refs)
        src-ids (set refs)
        match? (and registry (seq source-paths))
        missing-src (when match? (set/difference edn-ids src-ids))
        orphan-src (when match? (set/difference src-ids edn-ids))
        expansions (dep-expansions entities resolve-ref)
        missing-deps (when registry
                       (into {}
                             (keep (fn [[id {:noema.check/keys [missing]}]]
                                     (when (seq missing) [id missing])))
                             expansions))
        errors (cond-> errors
                 (seq dup-src)
                 (conj {:noema.check/error :duplicate-implementations
                        :ids dup-src})
                 (seq missing-src)
                 (conj {:noema.check/error :entity-without-source
                        :ids missing-src})
                 (seq orphan-src)
                 (conj {:noema.check/error :source-without-entity
                        :ids orphan-src})
                 (seq dup-edn)
                 (conj {:noema.check/error :duplicate-entity-ids
                        :ids dup-edn})
                 (seq dup-keys)
                 (conj {:noema.check/error :duplicate-entity-keys
                        :keys dup-keys})
                 (seq missing-deps)
                 (conj {:noema.check/error :missing-deps
                        :noema.check/by-entity missing-deps}))
        ;; Each entity carries its dep expansion inline — the "fully expanded
        ;; registry" view for humans and tooling (still not auto-exec).
        expanded-entities
        (mapv (fn [e]
                (merge e (get expansions (:noema.entity/id e)
                              {:noema.check/direct #{}
                               :noema.check/expanded #{}
                               :noema.check/missing #{}})))
              entities)]
    {:noema.check/entities expanded-entities
     :noema.check/sources (vec src)
     :noema.check/dep-expansion expansions
     :noema.check/errors errors}))

