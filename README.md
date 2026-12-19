# noema

Declare entities in EDN and find them by UUID, local name, type or tag.
Keep executable implementations in Clojure and bind them with Var metadata.

## Registry

Open [entities.edn](demo/registry/entities.edn) to see the Garden, Activity
and Acton declarations. An EDN file holds a vector of maps. To read it in a
local registry, run `clojure -M:repl` from the project root and evaluate

```clojure
(require '[noema.registry :as reg])

(def registry (reg/entities->registry
               (reg/read-edn-entities "registry/entities.edn")))

(reg/entity registry :read)
(reg/entity registry "236ef283-ab96-420e-920c-76cae907b640")
(reg/of-type registry :activity)
(reg/tagged registry :resources)
```

`read-edn-entities` accepts a classpath resource or file path. Copying the
EDN file preserves the declarations and IDs. A host that needs to execute
functions must supply compatible implementations.

## Registry design

Address an entity by its local name and use its UUID to refer to it across
scopes. Add an exact version to keep using a particular release. The
[registry design guide](doc/registry-design.md) follows `:send-message`
through the indexes and shows how two independent `:read` functions can
coexist.

## Let Noema assign IDs

Use plain keywords for field names and local values. The EDN field `:name`
is scoped to a type and registry. The optional `:id` is a UUID. On a
Clojure Var, `:id` tells Noema which function to bind by local name or UUID.
Clojure supplies the Var's own `:name` symbol, such as `read-video`.

```clojure
(def declarations
  [{:name :read
    :type :execution-function
    :docs "Read video content."}])

(defn ^{:id :read :impl :video :version "1.0.0"} read-video
  [{:keys [resource]}]
  (select-keys resource [:video]))

(def published (reg/publish! declarations "published/video.edn"))
(reg/resolve-id published :read)  ;; generated UUID
```

`publish!` takes the complete declaration sequence and a separate output
file. It returns a registry and saves the declarations with their IDs. Keep
that file with the project and use one writer per file. Republishing reuses
the IDs for matching types and names. Changes to a released descriptor
require a new version.
Publishers can use different output files for independent identities.

- A fresh file starts fresh identities. Removing an unversioned declaration
  from a publication removes its saved ID. Supply the original `:id` to keep it
  through a rename or restore it later.
- An explicit UUID or full UUID string is accepted. A conflicting ID for an
  existing type and name fails before the published file is replaced.
- `register` and `entities->registry` assign missing IDs in memory. Loading
  the original ID-free declarations again generates new IDs. Load the
  published EDN to recover saved IDs.
- The publication contains data only. Bind implementations separately.
  Domain fields such as `:activities` and `:behavior` pass through unchanged.

For existing publications, rename the old `:key` field to `:name` on
descriptors and versioned handler references before reloading. Keep the
published UUIDs and versions unchanged so saved references still resolve.

## Store and restore a registry

Use one store per publisher. Both adapters implement the
[storage port](src/noema/storage/port.clj) and follow the same publication
rules. Try this in `clojure -M:repl`.

```clojure
(require '[noema.registry :as reg]
         '[noema.storage.memory :as memory]
         '[noema.storage.file :as file]
         '[noema.types-demo :as types]
         '[noema.exec :as exec])

(def store (memory/store))
;; For a persistent publication, use (file/store "published/resources.edn").
(reg/publish! (reg/read-edn-entities "registry/video.edn") store)

(def local (-> (reg/restore store)
               types/register-types
               (reg/bind-sources '[noema.video])))

(exec/invoke local :acton :resources
             {:activity :read-resource :resource {:video "clip.mp4"}})
;; => {:video "clip.mp4"}
```

- Use `publish!` for declarations. Use `(reg/save! local store)` for a registry
  that already has UUIDs and may have bound functions. Both operations keep
  all releases and replace the unversioned and revisioned declarations with
  the supplied snapshot. Both return a local registry with unbound functions.
- `restore` rebuilds the indexes from the saved descriptors. The host supplies
  type definitions and trusted namespaces on each start. The store holds
  declaration data, including implementation selectors and UUIDs. Runtime
  bindings, derived graphs and live Garden state stay outside it.
- A new store starts empty. A file path is shorthand for `file/store`.
  Use one writer process per file. The file adapter writes a temporary sibling
  and replaces the publication atomically. The memory adapter keeps EDN for
  the lifetime of the store.
- Restore and bind independent publishers separately before merging their
  registries. This keeps local names like `:read` unambiguous during binding.

The [storage demo](demo/README.md#phase-5--storage) reopens a publication
in a fresh JVM and invokes a historical release.

## Resolve and pin a version

A local name identifies one UUID within a type. Several releases can share
that UUID. Resolve a request once and keep the returned EDN map with the
installation. Pass that map to `entity`, `invoke` or `exec` to use the exact
release again.

```clojure
(require '[noema.registry :as reg]
         '[noema.exec :as exec]
         '[noema.types-demo :as demo])

(def registry
  (-> (reg/load-registry ["registry/versions.edn"])
      demo/register-types
      (reg/bind-sources '[noema.video noema.versions-demo])))

(def pin (reg/resolve-version registry :acton :resources "^1.0.0"))
(select-keys pin [:type :requested :version])
;; => {:type :acton :requested "^1.0.0" :version "1.1.0"}

(exec/invoke registry :acton pin
             {:activity :read-resource
              :resource {:video "clip.mp4" :metadata {:duration 12}}})
;; => {:video "clip.mp4" :metadata {:duration 12}}
```

| Request | Selection |
| --- | --- |
| `"1.0.0"` | Exactly that release |
| `"^1.0.0"` | Highest stable release from 1.0.0 up to, but excluding, 2.0.0 |
| `"^0.2.0"` | Highest stable release from 0.2.0 up to, but excluding, 0.3.0 |
| `"^0.0.3"` | Only 0.0.3 |
| `:latest` | Highest stable release across major versions |

Versions use three numeric components. A prerelease such as
`"2.0.0-rc.1"` requires an exact request. Build suffixes and other range
operators are unsupported. An unsatisfied request raises `:version-not-found`.
Ordinary lookups, tag queries and the function graph use the latest stable
release. Use `reg/descriptors` to inspect all releases.

Type definitions can set `:versioning` to `:version` for immutable releases,
`:revision` for a nonnegative live counter, or `:none` for unversioned data.
Omitting the policy lets the descriptor choose. Each identity keeps one
mode. An update to live data must increase its revision. Merges retain the
highest revision and reject conflicting copies of the same revision or release.

`publish!` retains earlier releases in the EDN file even when omitted from a
later publication. Reusing an existing UUID and version with different data
fails before the file changes. Publish and reload the saved EDN to keep pins
valid across processes. The host decides when to replace a saved pin.

A versioned execution function matches a Var with the same version by
default. Set `:implementation {:id :video :version "1.2.0"}` to select
independently by the Var's `:impl` and `:version` metadata. Every declared
function release needs a matching trusted Var when binding. Code stays on
the host. Keep older implementations available under distinct Vars.

For nested calls that must stay pinned, specify the exact handler reference
in the Acton, as in `{:handler {:name :read :version "1.0.0"}}`. A bare
`:read` follows the current release. The [versions demo](demo/README.md#phase-4--versions)
shows the two calls side by side.

## Looking up names

Names are unique per type within a set of declarations. An Activity and a
Tool can both use `:read`. Use `(reg/entity registry :activity :read)` to
choose the Activity. A missing match returns nil. Registration rejects
conflicting UUIDs and duplicate unversioned names within a type.

Resolve local handler names and attach implementations before combining
independent registries with `reg/merge-registries`. For unversioned data, the last
descriptor for the same ID wins. Different IDs sharing the same name survive the merge.
An ambiguous lookup throws `ExceptionInfo` with `:error :ambiguous-name` and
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

Each file must contain one EDN vector. An embedded `:impl`
is rejected. The host chooses trusted namespaces explicitly. Binding
requires one matching public Var for each function release and rejects
duplicate or unmatched implementations. Optional `:impl` and
`:version` metadata describe the implementation. You can
inspect them on the Var or in the static checker's `:sources`.

## Register and invoke entity types

The application supplies type definitions in trusted Clojure code. The
registry checks the schema against every matching descriptor already
loaded and against each later registration. A schema is a predicate on the
normalized descriptor or a compiled Clojure spec. Both `:schema` and
`:invoke` are optional.

```clojure
(require '[noema.registry :as reg]
         '[noema.exec :as exec]
         '[noema.check :as check]
         '[noema.types-demo :as demo])

(def local
  (-> (reg/load-registry ["registry/activities.edn" "registry/video.edn"])
      (reg/register-type {:name :activity :schema demo/valid-activity?})
      (reg/register-type {:name :acton :schema demo/valid-acton?
                          :invoke demo/invoke-acton})
      (reg/bind-sources '[noema.video])))

(exec/invoke local :acton :resources
             {:activity :read-resource :resource {:video "clip.mp4"}})
;; => {:video "clip.mp4"}
```

`invoke` resolves a name or UUID within the requested type, then calls the
registered function with the entity and request. The Activity is available
through `(reg/entity local :activity :read-resource)`. Invoking it raises
`:not-invocable`. Entities with unregistered types can be inspected and
receive the common field checks. Calling one raises `:unregistered-type`.

Type definitions live in the registry's `:types` map. Registering a name
twice fails. Independent registries can define a type differently. A merge
requires equal definitions for any type they share and validates the
resulting entities. Reuse the same named functions across registries you
intend to merge.

Pass a registry as the first argument to `(reg/publish! local declarations path)`
or `(check/check-paths local paths sources)` to use its type definitions.
Both operate on the supplied declarations only. Published EDN contains
descriptors. Register the trusted types again on the receiving host.

## Execution functions

The loader requires implementations only for entities of type `:execution-function`. A Var may reference
a function's ID or local name. `exec/exec` delegates to `invoke` with
`:execution-function` as the type. The graph builder indexes execution
functions by ID. Publishing and merging resolve local function names in
`:deps` to their IDs. Nested two-argument `exec` calls inherit
the caller's registry. A top-level two-argument call uses the installed registry.

The [function declarations](demo/registry/fixtures.edn) use the same vector
format. [demo_impl.clj](demo/noema/demo_impl.clj) supplies the Clojure Vars
with `:id` metadata. To run the example in a fresh REPL, evaluate

```clojure
(require '[noema.registry :as reg]
         '[noema.exec :as exec])

(reg/load! ["registry/fixtures.edn"] '[noema.demo-impl])
(exec/exec :greet {:name "Ada"})
;; => {:message "hello, Ada"}
```

## Public surface (v1)

| Fn | Role |
|----|------|
| `noema.registry/resolve-version` | pin a typed name or UUID to a release |
| `noema.registry/descriptors` | inspect all declarations, including historical releases |
| `noema.registry/register-type` | register a type and validate its existing entities |
| `noema.exec/invoke` | invoke by type and local name or UUID |
| `noema.registry/publish!` | save declarations with stable IDs and return a local registry |
| `noema.registry/save!` | publish a local registry after removing runtime bindings |
| `noema.registry/restore` | rebuild a local registry from stored descriptors |
| `noema.storage.memory/store` / `noema.storage.file/store` | open an independent memory store or a persistent EDN file |
| `noema.registry/load-registry` | load EDN locally, optionally binding trusted namespaces |
| `noema.registry/bind-sources` | bind annotated Vars to an existing registry |
| `noema.registry/load!` | load, bind and install the global registry |
| `noema.graph/build-graph` | registry → property multigraph |
| `noema.registry/entities->registry` / `register` | build or extend an immutable registry |
| `noema.registry/entity` / `of-type` / `tagged` | lookup by ID, name, type or tag |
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

Integrant is optional.
