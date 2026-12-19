(ns noema.check
  "Static checker: EDN entities + source forms with :id (no eval)."
  (:require [clojure.set :as set]
            [noema.registry :as reg]
            #?(:clj [clojure.java.io :as io])))

(defn- check-file [state path]
  (try
    (reduce-kv
     (fn [{:keys [registry] :as result} index declaration]
       (try
         (assoc result :registry (reg/register registry declaration))
         (catch #?(:clj clojure.lang.ExceptionInfo :cljs :default) ex
           (let [{:keys [error id name] :as detail} (ex-data ex)]
             (update result :errors conj
                     (case error
                       :duplicate-entity-names {:error error :names #{name}}
                       :duplicate-entity-ids {:error error :ids #{id}}
                       (assoc detail :path path :index index :entity declaration)))))))
     state (reg/read-edn-entities path))
    (catch #?(:clj clojure.lang.ExceptionInfo :cljs :default) ex
      (update state :errors conj (ex-data ex)))))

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

(defn- dep-expansions [registry]
  ;; Local dependency names refer to the current release. Check every historical
  ;; descriptor as a root, even if a newer release removed a dependency.
  (let [deps (fn [e] (into #{} (map #(reg/resolve-id registry :execution-function %)) (:deps e)))
        current (into {} (map (juxt :id deps)) (reg/of-type registry :execution-function))]
    (into {}
          (for [e (reg/descriptors registry) :when (= :execution-function (:type e))
                :let [id (:id e)
                      ref (if (:version e) (select-keys e [:id :version]) id)]]
            [ref (expand-deps (assoc current id (deps e)) id)]))))

(defn check-paths
  "Compare declarations with source annotations without evaluating source files.
  Pass a registry first to run its trusted schemas. Empty source-paths skips binding checks."
  ([edn-paths source-paths]
   (check-paths (reg/entities->registry []) edn-paths source-paths))
  ([registry edn-paths source-paths]
   (let [base (assoc (reg/entities->registry []) :types (:types registry))
         {:keys [registry errors]} (reduce check-file {:registry base :errors []} edn-paths)
         sources (vec (mapcat source-ids-in-file source-paths))
         binding-error (when (and (seq source-paths) (empty? errors))
                         (try (reg/resolve-implementations registry sources) nil
                              (catch #?(:clj clojure.lang.ExceptionInfo :cljs :default) ex
                                (ex-data ex))))
         expansions (dep-expansions registry)
         missing (into {} (keep (fn [[ref {:keys [missing]}]]
                                  (when (seq missing) [ref missing]))) expansions)]
     {:entities (mapv (fn [e]
                        (let [ref (if (:version e) (select-keys e [:id :version]) (:id e))]
                          (merge e (get expansions ref {:direct #{} :expanded #{} :missing #{}}))))
                      (reg/descriptors registry))
      :sources sources
      :dep-expansion expansions
      :errors (cond-> errors
                binding-error (conj binding-error)
                (seq missing) (conj {:error :missing-deps :by-entity missing}))})))
