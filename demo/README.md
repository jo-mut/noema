# noema demo

Run these commands from the noema project root. The examples use local data and
need no running iNasisi services.

| Command | What it shows |
| --- | --- |
| `clojure -M:demo` | Both walkthroughs |
| `clojure -M:demo registry` | Phase 1. Register and query a Garden, Activity and Acton |
| `clojure -M:demo functions` | Existing function loader, graph, invocation, overrides, rules and static checks |

See the [full demo walkthrough](../doc/demo-walkthrough.md) for a file-by-file explanation, expected results and REPL examples.

## Phase 1 — Registry

Start with [entities.edn](registry/entities.edn). It holds the Travel Garden,
the read Activity and the Resources Acton. The Acton lists the Activity in
its own map. [registry_demo.clj](noema/registry_demo.clj) reads these maps
and shows the registry before and after adding the Acton.
Registering it makes the definition discoverable. Installing it in a Garden
and routing requests remain iNasisi runtime responsibilities.

Start a REPL with `clojure -M:repl` and try these forms.

```clojure
(require '[noema.registry-demo :as demo]
         '[noema.registry :as reg])

(reg/entity demo/extended :inasisi.activity.resource/read)
(reg/entity demo/extended (:noema.entity/id demo/read-resource))

;; The original registry has no Actons. The extended one has Resources.
(reg/of-type demo/registry :inasisi.type/acton)
(reg/of-type demo/extended :inasisi.type/acton)

;; Both the Activity and the Acton carry the resources tag.
(reg/tagged demo/extended :domain/resources)

;; Try registering Resources again to see the duplicate ID error.
(reg/register demo/extended demo/resources)
```

Edit a declaration in `demo/registry/entities.edn`, then evaluate `(require 'noema.registry-demo :reload)`
and `(demo/walkthrough)` to see the effect. Each lookup uses an explicit registry.

## Existing function walkthrough

[runtime_demo.clj](noema/runtime_demo.clj) loads the [greeting declarations](registry/fixtures.edn)
and their [implementations](noema/demo_impl.clj). These are the same inputs used
by the tests. The walkthrough restores the previously installed registry on exit.
