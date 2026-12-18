# noema

Declare entities in EDN and find them by UUID, semantic key, type or tag.
Keep executable implementations in Clojure and bind them with Var metadata.

## Registry

Open [entities.edn](demo/registry/entities.edn) to see the Garden, Activity
and Acton declarations. An EDN file holds a vector of maps. To read it in a
local registry, run `clojure -M:repl` from the project root and evaluate

```clojure
(require '[noema.registry :as reg])

(def registry (reg/entities->registry
               (reg/read-edn-entities "registry/entities.edn")))

(reg/entity registry :inasisi.activity.resource/read)
(reg/entity registry "236ef283-ab96-420e-920c-76cae907b640")
(reg/of-type registry :inasisi.type/activity)
(reg/tagged registry :domain/resources)
```

`read-edn-entities` accepts a classpath resource or file path. Copying the
EDN file preserves the declarations and IDs. A host that needs to execute
functions must supply compatible implementations.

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

The [function declarations](demo/registry/fixtures.edn) use the same vector
format. [demo_impl.clj](demo/noema/demo_impl.clj) supplies the Clojure Vars
with `:noema.source/id` metadata. To run the example in a fresh REPL, evaluate

```clojure
(require '[noema.registry :as reg]
         '[noema.exec :as exec])

(reg/load! ["registry/fixtures.edn"] '[noema.demo-impl])
(exec/exec :fn.demo/greet {:demo/name "Ada"})
;; => {:demo/message "hello, Ada"}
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

## Demo

Run `clojure -M:demo` from the project root. The [demo guide](demo/README.md)
shows how to explore the registry in a REPL or run either walkthrough on its own.

## Develop

```bash
clojure -M:test
bb check
```

No Integrant in core. Keyword root: `noema.*`.
