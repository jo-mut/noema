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
            [noema.topo :as topo]
            [noema.demo-impl]))

(defn- banner [title]
  (println)
  (println "────────────────────────────────────────")
  (println title)
  (println "────────────────────────────────────────"))

(defn- show [label value]
  (println (str label ":"))
  ;; Print FQ keys in full (:noema.entity/id) instead of #:noema.entity{:id …}
  (binding [*print-namespace-maps* false]
    (pp/pprint value))
  (println))


(defn- functions []
  (banner "1. Load — EDN declarations + Vars with :noema.source/id")
  (println "EDN owns the contract (id, tags, context, response, deps).")
  (println "defn owns the impl; metadata links them:")
  (println "  (defn ^{:noema.source/id :fn.demo/greet} greet [arg] …)")
  (let [registry (reg/load! ["registry/fixtures.edn"] '[noema.demo-impl])]
    (show "registry keys" (keys (:noema.registry/entities registry)))
    (show "one entry (after load — note :impl is a Var)"
          (reg/entity :fn.demo/greet))
    (show "tag index :demo/hello"
          (get-in registry [:noema.registry/tag->ids :demo/hello]))

    (banner "2. Graph — reify deps/context/response/tags into G=(V,E,λ)")
    (let [g (graph/build-graph registry)]
      (show "fn vertices"
            (into #{}
                  (comp (filter #(= :noema.vertex.kind/fn (first %)))
                        (map second))
                  (keys (:noema.graph/vertices g))))
      (show "edge count" (count (:noema.graph/edges g)))
      (show "who consumes :demo/name?" (q/consumers-of g :demo/name))
      (show "who produces :demo/message?" (q/producers-of g :demo/message))
      (show "blast radius of changing :fn.demo/format"
            (q/blast-radius g :fn.demo/format))
      (show "topo order on :depends-on (dependee before depender)"
            (mapv second (topo/topological-order g)))

      (banner "3. Exec — one name, one arg map, nested calls via exec")
      (println "greet does not call format-greeting directly;")
      (println "it calls (exec :fn.demo/format arg) so stubs/history stay uniform.")
      (show "result"
            (exec/exec :fn.demo/greet {:demo/name "Ada"}))

      (banner "4. with-redefs — works because :impl is the Var (the box)")
      (with-redefs [noema.demo-impl/format-greeting
                    (fn [_] {:demo/message "STUB from with-redefs"})]
        (show "exec while format-greeting is redefined"
              (exec/exec :fn.demo/greet {:demo/name "Ada"})))
      (show "exec after with-redefs ends (original Var binding restored)"
            (exec/exec :fn.demo/greet {:demo/name "Ada"}))

      (banner "5. Inject — stub by entity id without knowing the Var")
      (show "result"
            (exec/exec :fn.demo/greet
                       {:demo/name "Ada"
                        :noema.exec/inject
                        {:fn.demo/format
                         (fn [_] {:demo/message "STUB from inject"})}}))

      (banner "6. Rules — select by tags, then when/then on entity metadata")
      (let [!matched (atom [])]
        (rules/apply-rules!
         registry
         [{:noema.rule/select
           {:noema.rule.select/all  [:demo/hello]
            :noema.rule.select/none [:scope/internal]}
           :noema.rule/then
           (fn [e] (swap! !matched conj (:noema.entity/id e)))}])
        (show "entities tagged :demo/hello but not :scope/internal"
              @!matched))

      (banner "7. Static check — same EDN + source files, no JVM exec needed")
      (println "Fully expanded registry view: each entity keeps its declaration")
      (println "and gains :noema.check/direct|expanded|missing (declared")
      (println "dep closure — not auto-run by exec).")
      (let [report (check/check-paths
                    ["demo/registry/fixtures.edn"]
                    ["demo/noema/demo_impl.clj"])]
        (show "check report (errors should be empty)"
              (select-keys report
                           [:noema.check/entities
                            :noema.check/sources
                            :noema.check/errors])))))


    (banner "Done")
    (println "Pieces that fit together:")
    (println "  EDN entity  →  registry entry  →  graph edges")
    (println "  source/id   →  Var on :impl    →  (exec id arg)")
    (println "  tags        →  inverted index  →  categorical rules")
    (println "  deps        →  :depends-on     →  topo / blast radius")
    (println "  deps        →  check expansion →  closure ready before call")
    (println))

(defn bindings-walkthrough []
  (let [installed (reg/current)
        data (reg/load-registry ["registry/video.edn"])
        local (reg/bind-sources data '[noema.video])
        handler (get-in (reg/entity local :inasisi.type/acton :resources) [:behavior :handler])
        function (reg/entity local :noema.type/execution-function handler)
        id (:noema.entity/id function)]
    {:handler handler
     :same-id? (= id (reg/resolve-id data :noema.type/execution-function handler))
     :implementation (select-keys (meta (:noema.entity/impl function))
                                  [:noema.source/id :noema.source/impl :noema.source/version])
     :result (exec/exec local id {:resource {:video "clip.mp4"}})
     :installed-registry-unchanged? (identical? installed (reg/current))}))

(defn -main [& [section]]
  (when-not (contains? #{nil "registry" "bindings" "functions"} section)
    (throw (ex-info "Use clojure -M:demo [registry|bindings|functions]" {:section section})))
  (when (or (nil? section) (= section "registry"))
    (banner "Phase 1 — Registry")
    (show "A Garden, an Activity and an Acton" (registry-demo/walkthrough)))
  (when (or (nil? section) (= section "bindings"))
    (banner "Phase 2 — Local loading and binding")
    (show "Resolve the Acton handler and invoke the bound function" (bindings-walkthrough)))
  (when (or (nil? section) (= section "functions"))
    (let [previous (reg/current)]
      (try
        (functions)
        (finally (reg/install! previous))))))
