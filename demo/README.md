# noema demo

Run these commands from the noema project root. The examples use local data and
need no running iNasisi services.

| Command | What it shows |
| --- | --- |
| `clojure -M:demo` | All six walkthroughs |
| `clojure -M:demo registry` | Phase 1. Register and query a Garden, Activity and Acton |
| `clojure -M:demo bindings` | Phase 2. Load EDN locally and bind trusted Clojure functions |
| `clojure -M:demo types` | Phase 3. Validate an Activity and invoke an Acton |
| `clojure -M:demo versions` | Phase 4. Compare a pinned Acton with an available upgrade |
| `clojure -M:demo storage` | Phase 5. Restore an Acton and invoke a historical release |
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

(reg/entity demo/extended :read)
(reg/entity demo/extended (:id demo/read-resource))

;; The original registry has no Actons. The extended one has Resources.
(reg/of-type demo/registry :acton)
(reg/of-type demo/extended :acton)

;; Both the Activity and the Acton carry the resources tag.
(reg/tagged demo/extended :resources)

;; Try registering Resources again to see the duplicate ID error.
(reg/register demo/extended demo/resources)
```

Edit a declaration in `demo/registry/entities.edn`, then evaluate `(require 'noema.registry-demo :reload)`
and `(demo/walkthrough)` to see the effect. Each lookup uses an explicit registry.

## Same name, different types

Try this in the same REPL. Give the Activity and Acton the same short name
in a separate registry. The original descriptors stay unchanged.

```clojure
(def scoped
  (reg/entities->registry
   [demo/read-resource
    (assoc demo/resources :name :read)]))

(reg/entity scoped :activity :read)
(reg/entity scoped :acton :read)

;; A name alone would be ambiguous. Inspect the types and IDs.
(try (reg/entity scoped :read)
     (catch clojure.lang.ExceptionInfo e (ex-data e)))
```

## Phase 2 — Local loading and binding

Run `clojure -M:demo bindings` or try the following in a fresh REPL.

```clojure
(require '[noema.registry :as reg]
         '[noema.exec :as exec])

(def data (reg/load-registry ["registry/video.edn"]))
(def local (reg/bind-sources data '[noema.video]))
(exec/exec local :read {:resource {:video "clip.mp4"}})
;; => {:video "clip.mp4"}
```

[video.edn](registry/video.edn) declares the Acton and its function.
[video.clj](noema/video.clj) supplies the annotated function. The printed
demo resolves the Acton's handler locally and calls it by UUID. It shows
the handler, implementation metadata from the Clojure Var and the result.
Run `bb check` to check the source annotations against each set of declarations.

## Phase 3 — Entity types and invocation

Run `clojure -M:demo types` to see the Resources Acton handle a read.

```clojure
{:activity :read-resource
 :acton :resources
 :result {:video "clip.mp4"}}
```

The [type definitions](noema/types_demo.clj) validate the
[Activity](registry/activities.edn) and the [Acton](registry/video.edn).
Only the Acton has an invocation function. It checks which Activity the
request names, then calls the bound video handler in the same registry.
This local example leaves Garden routing, grants and history to iNasisi.

## Phase 4 — Versions

Run `clojure -M:demo versions`. The demo first resolves `^1.0.0` with
only version 1.0.0 available. It then adds 1.1.0 and invokes both releases
in the updated registry.

```clojure
{:requested "^1.0.0"
 :pinned {:version "1.0.0" :result {:video "clip.mp4"}}
 :upgrade {:version "1.1.0"
           :result {:video "clip.mp4" :metadata {:duration 12}}}}
```

[versions.edn](registry/versions.edn) pins each Acton to its own handler
release. The new function declaration uses implementation 1.2.0 from
[versions_demo.clj](noema/versions_demo.clj). The original still uses
[video.clj](noema/video.clj). The demo keeps the saved selection in memory
and leaves the installed registry unchanged.

## Phase 5 — Storage

Run `clojure -M:demo storage` to try the memory adapter. To see the same
Acton survive a restart, run these two commands from the project root.

```bash
clojure -M:demo storage target/storage.edn
clojure -M:demo storage target/storage.edn
```

The [storage walkthrough](noema/storage_demo.clj) publishes the Activity and
both Phase 4 releases when the file is absent. On the next run it reads the
existing file, registers the types and binds the trusted video functions.
Compare the Acton UUID across the two runs. Both should show version
`"1.0.0"` and return `{:video "clip.mp4"}`. Open the file to see the UUIDs,
release declarations and handler references.

## Two publishers, one name

Run this command twice from the project root. It writes two files under
`target/readers`, a disposable demo directory.

```bash
clojure -M:repl -m noema.publication-demo target/readers
```

[Video](registry/video.edn) and [Metadata](registry/metadata.edn) each
declare a `:resources` Acton with `:behavior {:handler :read}`. Both authors
use `:id :read` on their [video](noema/video.clj) and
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
