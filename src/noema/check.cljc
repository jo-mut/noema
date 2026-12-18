(ns noema.check
  "Static checker: EDN entities + source forms with :id (no eval)."
  (:require [clojure.set :as set]
            [noema.registry :as reg]
            #?(:clj [clojure.java.io :as io])))

(defn- entity-results [registry path]
  (try
    (into []
          (map-indexed
           (fn [i e]
             (try
               {:ok true :entity (reg/validate-entity! registry e)}
               (catch #?(:clj clojure.lang.ExceptionInfo :cljs :default) ex
                 (assoc (ex-data ex) :path path :index i :entity e)))))
          (map reg/normalize-entity (reg/read-edn-entities path)))
    (catch #?(:clj clojure.lang.ExceptionInfo :cljs :default) ex
      (let [{:keys [error index]} (ex-data ex)]
        [(cond-> {:error (or error :invalid-edn) :path path}
           (some? index) (assoc :index index))]))))

(defn- form->source
  "Read metadata from a public defn name and its optional attribute map."
  [form]
  (when (and (seq? form) (= 'defn (first form)))
    (let [[_ name-sym & body] form
          attrs (first (if (string? (first body)) (next body) body))
          metadata (merge (meta name-sym) (when (map? attrs) attrs))]
      (when (and (:id metadata) (not (:private metadata)))
        (select-keys metadata [:id :impl :version])))))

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
                (when-let [source (form->source form)]
                  (assoc source :path path))))
        (read-forms path)))

(defn expand-deps
  "Transitive closure of :deps starting from `root-id`.

  This is the declared dependency expansion you need to understand before
  evaluation — every entity that must exist for `root-id`'s closure to be
  complete. It does **not** mean those deps are auto-invoked; `exec` still
  only runs what the impl (or caller) explicitly `(exec …)`s.

  Returns {:direct … :expanded … :missing …}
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
          {:direct direct
           :expanded expanded
           :missing missing})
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
                              [(:id e)
                               (into #{} (map resolve-ref) (:deps e))]))
                       entities)]
    (into {}
          (map (fn [e]
                 (let [id (:id e)]
                   [id (expand-deps id->deps id)])))
          entities)))

(defn- duplicates [refs]
  (into #{} (keep (fn [[k n]] (when (> n 1) k))) (frequencies refs)))

(defn- check-declarations
  [edn-results source-paths]
  (let [errors (filterv :error edn-results)
        entities (into [] (comp (filter :ok) (map :entity)) edn-results)
        ids (map :id entities)
        dup-edn (duplicates ids)
        keyed (filter :key entities)
        pairs (map (juxt :type :key) keyed)
        dup-keys (into #{} (map second) (duplicates pairs))
        registry (when-not (or (seq dup-edn) (seq dup-keys))
                   (reg/entities->registry entities))
        resolve-ref #(reg/resolve-id registry :execution-function %)
        edn-ids (get-in registry [:type->ids :execution-function] #{})
        src (mapcat source-ids-in-file source-paths)
        refs (map (comp resolve-ref :id) src)
        dup-src (duplicates refs)
        src-ids (set refs)
        match? (and registry (seq source-paths))
        missing-src (when match? (set/difference edn-ids src-ids))
        orphan-src (when match? (set/difference src-ids edn-ids))
        expansions (dep-expansions (filter #(= :execution-function (:type %)) entities) resolve-ref)
        missing-deps (when registry
                       (into {}
                             (keep (fn [[id {:keys [missing]}]]
                                     (when (seq missing) [id missing])))
                             expansions))
        errors (cond-> errors
                 (seq dup-src)
                 (conj {:error :duplicate-implementations
                        :ids dup-src})
                 (seq missing-src)
                 (conj {:error :entity-without-source
                        :ids missing-src})
                 (seq orphan-src)
                 (conj {:error :source-without-entity
                        :ids orphan-src})
                 (seq dup-edn)
                 (conj {:error :duplicate-entity-ids
                        :ids dup-edn})
                 (seq dup-keys)
                 (conj {:error :duplicate-entity-keys
                        :keys dup-keys})
                 (seq missing-deps)
                 (conj {:error :missing-deps
                        :by-entity missing-deps}))
        ;; Each entity carries its dep expansion inline — the "fully expanded
        ;; registry" view for humans and tooling (still not auto-exec).
        expanded-entities
        (mapv (fn [e]
                (merge e (get expansions (:id e)
                              {:direct #{}
                               :expanded #{}
                               :missing #{}})))
              entities)]
    {:entities expanded-entities
     :sources (vec src)
     :dep-expansion expansions
     :errors errors}))

(defn check-paths
  "Compare declarations with source annotations without evaluating source files.
  Pass a registry first to run its trusted schemas. Empty source-paths skips binding checks."
  ([edn-paths source-paths]
   (check-paths (reg/entities->registry []) edn-paths source-paths))
  ([registry edn-paths source-paths]
   (check-declarations (mapcat (partial entity-results registry) edn-paths) source-paths)))
