# noema

Register Clojure maps by UUID and find them by semantic key, type or tag.
Execution functions can also use the existing EDN loader and Var bindings.

## Registry

```clojure
(require '[noema.registry :as reg])

(def read-activity
  #:noema.entity{:id #uuid "236ef283-ab96-420e-920c-76cae907b640"
                 :key :activity/read
                 :type :example/activity
                 :tags #{:example/resources}
                 :ref :contracts/read})

(def registry (reg/entities->registry [read-activity]))

(reg/entity registry :activity/read)   ;; read-activity
(reg/entity registry "236ef283-ab96-420e-920c-76cae907b640")
(reg/of-type registry :example/activity)  ;; [read-activity]
(reg/tagged registry :example/resources)  ;; [read-activity]
```

The registry accepts UUIDs or full UUID strings and stores native UUIDs.
Types are keywords. A semantic key is optional. Domain fields such as
`:noema.entity/ref` pass through unchanged.

`(reg/register registry descriptor)` returns a new registry. Neither it nor
`entities->registry` changes the installed registry. Registration rejects
duplicate IDs, duplicate keys and keys that collide with legacy keyword IDs.
When merging registries, the last descriptor for an ID wins. Distinct IDs
cannot share a key in the merged registry.

## Execution functions

Existing functions may keep keyword IDs. The loader requires implementations
only for entities of type `:noema.type/execution-function`. A Var may reference
a function's ID or semantic key. The current graph builder still expects a
function-only registry with keyword IDs.

```clojure
;; EDN — vector of entity maps
[{:noema.entity/id       :fn.demo/greet
  :noema.entity/type     :noema.type/execution-function
  :noema.entity/tags     #{:demo/hello}
  :noema.entity/docs     "Greet someone."
  :noema.entity/context  [:demo/name]
  :noema.entity/response [:demo/message]
  :noema.entity/deps     #{}}]

;; impl
(defn ^{:noema.source/id :fn.demo/greet}
  greet
  [{:keys [demo/name]}]
  {:demo/message (str "hello, " name)})

(noema.registry/load! ["…/fixtures.edn"] '[my.ns])
(noema.exec/exec :fn.demo/greet {:demo/name "Ada"})
```

## Public surface (v1)

| Fn | Role |
|----|------|
| `noema.registry/load!` | EDN + source/id vars → registry |
| `noema.graph/build-graph` | registry → property multigraph |
| `noema.registry/entities->registry` / `register` | build or extend an immutable registry |
| `noema.registry/entity` / `of-type` / `tagged` | lookup by ID, key, type or tag |
| `noema.exec/exec` | named invoke (CLJ) |
| `noema.rules/apply-rules!` | categorical select + when/then |
| `noema.check/check-paths` | static check (bb / JVM) |

`run-graph` is experimental / opt-in (not required for named `exec`).

## Runtime demo

Print-driven walkthrough of load → graph → exec → with-redefs → inject → rules → check:

```bash
clojure -M:demo
```

Source: [`dev/noema/runtime_demo.clj`](dev/noema/runtime_demo.clj).

## Develop

```bash
clojure -M:test
bb check
```

No Integrant in core. Keyword root: `noema.*`.
