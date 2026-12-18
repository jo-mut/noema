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

## Let Noema assign IDs

A developer can write a local key and a type in EDN and use the same key
in Clojure Var metadata. `#:noema.entity` qualifies the map fields. The
value `:read` stays local.

```clojure
(def declarations
  [#:noema.entity{:key :read
                  :type :noema.type/execution-function
                  :docs "Read video content."}])

(def published (reg/publish! declarations "published/video.edn"))
(reg/resolve-id published :read)  ;; generated UUID
```

`publish!` takes the complete declaration sequence and a separate output
file. It returns a registry and saves the declarations with their IDs. Keep
that file with the project and use one writer per file. Republishing reuses
the IDs for matching types and keys even when order, docs or code change.
Publishers can use different output files for independent identities.

- A fresh file starts fresh identities. Removing a declaration from a
  publication removes its saved ID. Supply the original `:noema.entity/id`
  to keep it through a rename or restore it later.
- An explicit UUID or full UUID string is accepted. A conflicting ID for an
  existing type and key fails before the published file is replaced.
- `register` and `entities->registry` assign missing IDs in memory. Loading
  the original ID-free declarations again generates new IDs. Load the
  published EDN to recover saved IDs.
- The publication contains data only. Bind implementations separately.
  Domain fields such as `:activities` and `:behavior` pass through unchanged.

## Looking up names

Keys are unique per type within a set of declarations. An Activity and a
Tool can both use `:read`. Use `(reg/entity registry :activity :read)` to
choose the Activity. A missing match returns nil. Registration rejects
duplicate IDs and keys that collide with legacy keyword IDs.

Resolve local handler names and attach implementations before combining
independent registries with `reg/merge-registries`. The last descriptor for
the same ID wins. Different IDs sharing the same name survive the merge.
An ambiguous lookup throws `ExceptionInfo` with `:error :ambiguous-key` and
a `:candidates` map from type to a set of IDs. If both functions are called
`:read`, invoke by the UUID resolved locally. See the
[two-publisher demo](demo/README.md#two-publishers-one-name).

## Load and bind locally

```clojure
(require '[noema.registry :as reg]
         '[noema.exec :as exec])

(def data (reg/load-registry ["registry/video.edn"]))
(def local (reg/bind-sources data '[noema.video]))
(exec/exec local :read {:resource {:video "clip.mp4"}})
;; => {:video "clip.mp4"}
```

`load-registry` with paths alone reads EDN data. To load and bind in one
call, use `(reg/load-registry ["registry/video.edn"] '[noema.video])`.
You can also pass the registry returned by `publish!` to `bind-sources`.
These operations return local values. Use `load!` when you want to install
the completed registry globally.

Each file must contain one EDN vector. An embedded `:noema.entity/impl`
is rejected. The host chooses trusted namespaces explicitly. Binding
requires one public function Var per execution function and rejects
duplicate or unmatched implementations. Optional `:noema.source/impl` and
`:noema.source/version` metadata describe the implementation. You can
inspect them on the Var or in the static checker's `:noema.check/sources`.

## Execution functions

Existing functions may keep keyword IDs. The loader requires implementations
only for entities of type `:noema.type/execution-function`. A Var may reference
a function's ID or semantic key. The graph builder indexes execution
functions by ID. Publishing and merging resolve local function keys in
`:noema.entity/deps` to their IDs. Nested two-argument `exec` calls inherit
the caller's registry. A top-level two-argument call uses the installed registry.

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
| `noema.registry/publish!` | save declarations with stable IDs and return a local registry |
| `noema.registry/load-registry` | load EDN locally, optionally binding trusted namespaces |
| `noema.registry/bind-sources` | bind annotated Vars to an existing registry |
| `noema.registry/load!` | load, bind and install the global registry |
| `noema.graph/build-graph` | registry → property multigraph |
| `noema.registry/entities->registry` / `register` | build or extend an immutable registry |
| `noema.registry/entity` / `of-type` / `tagged` | lookup by ID, key, type or tag |
| `noema.exec/exec` | named invoke (CLJ) |
| `noema.rules/apply-rules!` | categorical select + when/then |
| `noema.check/check-paths` | static check (bb / JVM) |

`run-graph` is experimental / opt-in (not required for named `exec`).

## Demo

Run `clojure -M:demo` from the project root. The [demo guide](demo/README.md)
shows how to explore the registry in a REPL or run each walkthrough on its own.

## Develop

```bash
clojure -M:test
bb check
```

No Integrant in core. Keyword root: `noema.*`.
