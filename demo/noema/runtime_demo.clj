(ns noema.runtime-demo
  "Print-driven walkthrough of noema at runtime.

  Run:  clojure -M:demo
  Or:   clojure -M:repl -e \"(require 'noema.runtime-demo) (noema.runtime-demo/-main)\""
  (:require [clojure.pprint :as pp]
            [noema.check :as check]
            [noema.exec :as exec]
            [noema.graph :as graph]
            [noema.query :as q]
            [noema.registry :as reg]
            [noema.registry-demo :as registry-demo]
            [noema.rules :as rules]
            [noema.storage-demo :as storage-demo]
            [noema.topo :as topo]
            [noema.types-demo :as types-demo]
            [noema.versions-demo :as versions-demo]
            [noema.demo-impl]))

(defn- banner [title]
  (println)
  (println "────────────────────────────────────────")
  (println title)
  (println "────────────────────────────────────────"))

(defn- show [label value]
  (println (str label ":"))
  (pp/pprint value)
  (println))


(defn- functions []
  (banner "1. Load — EDN declarations + Vars with :id")
  (println "EDN owns the contract (id, tags, context, response, deps).")
  (println "defn owns the impl; metadata links them:")
  (println "  (defn ^{:id :greet} greet [arg] …)")
  (let [registry (reg/load! ["registry/fixtures.edn"] '[noema.demo-impl])]
    (show "registry names" (keys (:name->type->ids registry)))
    (show "one entry (after load — note :impl is a Var)"
          (reg/entity :greet))
    (show "tag index :hello"
          (get-in registry [:tag->ids :hello]))

    (banner "2. Graph — reify deps/context/response/tags into G=(V,E,λ)")
    (let [g (graph/build-graph registry)
          name-for #(:name (reg/entity registry %))
          format-id (reg/resolve-id registry :format)]
      (show "fn vertices"
            (into #{}
                  (comp (filter #(= :fn (first %)))
                        (map (comp name-for second)))
                  (keys (:vertices g))))
      (show "edge count" (count (:edges g)))
      (show "who consumes :name?" (set (map name-for (q/consumers-of g :name))))
      (show "who produces :message?" (set (map name-for (q/producers-of g :message))))
      (show "blast radius of changing :format"
            (set (map name-for (q/blast-radius g format-id))))
      (show "topo order on :depends-on (dependee before depender)"
            (mapv (comp name-for second) (topo/topological-order g)))

      (banner "3. Exec — one name, one arg map, nested calls via exec")
      (println "greet does not call format-greeting directly;")
      (println "it calls (exec :format arg) so stubs/history stay uniform.")
      (show "result"
            (exec/exec :greet {:name "Ada"}))

      (banner "4. with-redefs — works because :impl is the Var (the box)")
      (with-redefs [noema.demo-impl/format-greeting
                    (fn [_] {:message "STUB from with-redefs"})]
        (show "exec while format-greeting is redefined"
              (exec/exec :greet {:name "Ada"})))
      (show "exec after with-redefs ends (original Var binding restored)"
            (exec/exec :greet {:name "Ada"}))

      (banner "5. Inject — stub by local name without knowing the Var")
      (show "result"
            (exec/exec :greet
                       {:name "Ada"
                        :inject
                        {:format
                         (fn [_] {:message "STUB from inject"})}}))

      (banner "6. Rules — select by tags, then when/then on entity metadata")
      (let [!matched (atom [])]
        (rules/apply-rules!
         registry
         [{:select
           {:all  [:hello]
            :none [:internal]}
           :then
           (fn [e] (swap! !matched conj (:name e)))}])
        (show "entities tagged :hello but not :internal"
              @!matched))

      (banner "7. Static check — same EDN + source files, no JVM exec needed")
      (println "Fully expanded registry view: each entity keeps its declaration")
      (println "and gains :direct|expanded|missing (declared")
      (println "dep closure — not auto-run by exec).")
      (let [report (check/check-paths
                    ["demo/registry/fixtures.edn"]
                    ["demo/noema/demo_impl.clj"])]
        (show "check report (errors should be empty)"
              (select-keys report
                           [:entities
                            :sources
                            :errors])))))


    (banner "Done")
    (println "Pieces that fit together:")
    (println "  EDN entity  →  registry entry  →  graph edges")
    (println "  :id         →  Var on :impl    →  (exec id arg)")
    (println "  tags        →  inverted index  →  categorical rules")
    (println "  deps        →  :depends-on     →  topo / blast radius")
    (println "  deps        →  check expansion →  closure ready before call")
    (println))

(defn bindings-walkthrough []
  (let [data (reg/load-registry ["registry/video.edn"])
        local (reg/bind-sources data '[noema.video])
        handler (get-in (reg/entity local :acton :resources) [:behavior :handler])
        function (reg/entity local :execution-function handler)
        id (:id function)]
    {:handler handler
     :implementation (select-keys (meta (:impl function))
                                  [:id :impl :version])
     :result (exec/exec local id {:resource {:video "clip.mp4"}})}))

(defn -main [& [section path]]
  (when-not (contains? #{nil "registry" "bindings" "types" "versions" "storage" "functions"} section)
    (throw (ex-info "Use clojure -M:demo [registry|bindings|types|versions|storage|functions]" {:section section})))
  (when (or (nil? section) (= section "registry"))
    (banner "Phase 1 — Registry")
    (show "A Garden, an Activity and an Acton" (registry-demo/walkthrough)))
  (when (or (nil? section) (= section "bindings"))
    (banner "Phase 2 — Local loading and binding")
    (show "Resolve the Acton handler and invoke the bound function" (bindings-walkthrough)))
  (when (or (nil? section) (= section "types"))
    (banner "Phase 3 — Entity types and invocation")
    (show "Read a resource through the Acton" (types-demo/walkthrough)))
  (when (or (nil? section) (= section "versions"))
    (banner "Phase 4 — Version and implementation resolution")
    (show "Read using the pinned Acton and the available upgrade" (versions-demo/walkthrough)))
  (when (or (nil? section) (= section "storage"))
    (banner "Phase 5 — Storage")
    (show "Restore and invoke the Resources Acton" (storage-demo/walkthrough path)))
  (when (or (nil? section) (= section "functions"))
    (let [previous (reg/current)]
      (try
        (functions)
        (finally (reg/install! previous))))))
