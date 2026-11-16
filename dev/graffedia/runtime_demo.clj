(ns graffedia.runtime-demo
  "Print-driven walkthrough of graffedia at runtime.

  Run:  clojure -M:demo
  Or:   clojure -M:repl -e \"(require 'graffedia.runtime-demo) (graffedia.runtime-demo/-main)\""
  (:require [clojure.pprint :as pp]
            [graffedia.check :as check]
            [graffedia.exec :as exec]
            [graffedia.graph :as graph]
            [graffedia.query :as q]
            [graffedia.registry :as reg]
            [graffedia.rules :as rules]
            [graffedia.topo :as topo]
            [graffedia.demo-impl]))

(defn- banner [title]
  (println)
  (println "────────────────────────────────────────")
  (println title)
  (println "────────────────────────────────────────"))

(defn- show [label value]
  (println (str label ":"))
  ;; Print FQ keys in full (:graffedia.entity/id) instead of #:graffedia.entity{:id …}
  (binding [*print-namespace-maps* false]
    (pp/pprint value))
  (println))


(defn -main
  [& _]
  (reg/reset-registry!)

  (banner "1. Load — EDN declarations + Vars with :graffedia.source/id")
  (println "EDN owns the contract (id, tags, context, response, deps).")
  (println "defn owns the impl; metadata links them:")
  (println "  (defn ^{:graffedia.source/id :fn.demo/greet} greet [arg] …)")
  (let [registry (reg/load! ["registry/fixtures.edn"] '[graffedia.demo-impl])]
    (show "registry keys" (keys (:graffedia.registry/entities registry)))
    (show "one entry (after load — note :impl is a Var)"
          (reg/entity :fn.demo/greet))
    (show "tag index :demo/hello"
          (get-in registry [:graffedia.registry/tag->ids :demo/hello]))

    (banner "2. Graph — reify deps/context/response/tags into G=(V,E,λ)")
    (let [g (graph/build-graph registry)]
      (show "fn vertices"
            (into #{}
                  (comp (filter #(= :graffedia.vertex.kind/fn (first %)))
                        (map second))
                  (keys (:graffedia.graph/vertices g))))
      (show "edge count" (count (:graffedia.graph/edges g)))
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
      (with-redefs [graffedia.demo-impl/format-greeting
                    (fn [_] {:demo/message "STUB from with-redefs"})]
        (show "exec while format-greeting is redefined"
              (exec/exec :fn.demo/greet {:demo/name "Ada"})))
      (show "exec after with-redefs ends (original Var binding restored)"
            (exec/exec :fn.demo/greet {:demo/name "Ada"}))

      (banner "5. Inject — stub by entity id without knowing the Var")
      (show "result"
            (exec/exec :fn.demo/greet
                       {:demo/name "Ada"
                        :graffedia.exec/inject
                        {:fn.demo/format
                         (fn [_] {:demo/message "STUB from inject"})}}))

      (banner "6. Rules — select by tags, then when/then on entity metadata")
      (let [!matched (atom [])]
        (rules/apply-rules!
         registry
         [{:graffedia.rule/select
           {:graffedia.rule.select/all  [:demo/hello]
            :graffedia.rule.select/none [:scope/internal]}
           :graffedia.rule/then
           (fn [e] (swap! !matched conj (:graffedia.entity/id e)))}])
        (show "entities tagged :demo/hello but not :scope/internal"
              @!matched))

      (banner "7. Static check — same EDN + source files, no JVM exec needed")
      (println "Fully expanded registry view: each entity keeps its declaration")
      (println "and gains :graffedia.check/direct|expanded|missing (declared")
      (println "dep closure — not auto-run by exec).")
      (let [report (check/check-paths
                    ["test/resources/registry/fixtures.edn"]
                    ["test/graffedia/demo_impl.clj"])]
        (show "check report (errors should be empty)"
              (select-keys report
                           [:graffedia.check/entities
                            :graffedia.check/sources
                            :graffedia.check/errors])))))


    (banner "Done")
    (println "Pieces that fit together:")
    (println "  EDN entity  →  registry entry  →  graph edges")
    (println "  source/id   →  Var on :impl    →  (exec id arg)")
    (println "  tags        →  inverted index  →  categorical rules")
    (println "  deps        →  :depends-on     →  topo / blast radius")
    (println "  deps        →  check expansion →  closure ready before call")
    (println))

