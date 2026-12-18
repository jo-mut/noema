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

## Same key, different types

Try this in the same REPL. Give the Activity and Acton the same short key
in a separate registry. The original descriptors stay unchanged.

```clojure
(def scoped
  (reg/entities->registry
   [(assoc demo/read-resource :noema.entity/key :read)
    (assoc demo/resources :noema.entity/key :read :activities #{:read})]))

(reg/entity scoped :inasisi.type/activity :read)
(reg/entity scoped :inasisi.type/acton :read)

;; A key alone would be ambiguous. Inspect the types and IDs.
(try (reg/entity scoped :read)
     (catch clojure.lang.ExceptionInfo e (ex-data e)))
```

## Two publishers, one name

Run this command twice from the project root. It writes two files under
`target/readers`, a disposable demo directory.

```bash
clojure -M:repl -m noema.publication-demo target/readers
```

[Video](registry/video.edn) and [Metadata](registry/metadata.edn) each
declare a `:resources` Acton with `:behavior {:handler :read}`. Both authors
use `^{:noema.source/id :read}` on their [video](noema/video.clj) and
[metadata](noema/metadata.clj) functions. Neither has to type a UUID.

The [walkthrough](noema/publication_demo.clj) publishes each set of
declarations independently. It binds the annotated Var and looks up the
handler UUID locally, then combines both registries. It invokes the two
functions with the same input.

| Description | Result |
| --- | --- |
| Read video content. | `{:video "clip.mp4"}` |
| Read metadata about a video. | `{:metadata {:duration 12}}` |

The IDs differ between the two rows and stay the same on the second run.
Compare `demo/registry/video.edn` with `target/readers/video.edn` to see
where Noema saved the UUIDs. Keep real publications outside disposable
build directories. Removing the output and publishing again creates new IDs.

This example shows how an application can resolve a handler before merging.
The Acton maps illustrate lookup only. The demo runs without iNasisi and
leaves the installed registry alone.

## Existing function walkthrough

[runtime_demo.clj](noema/runtime_demo.clj) loads the [greeting declarations](registry/fixtures.edn)
and their [implementations](noema/demo_impl.clj). These are the same inputs used
by the tests. The walkthrough restores the previously installed registry on exit.
