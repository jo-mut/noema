# noema demo walkthrough

This guide follows the Clojure demo with EDN declarations. It covers six examples that you can run independently.

- [The registry](#the-registry) shows how a Travel Garden, a read Activity and a Resources Acton can coexist as portable EDN data. You can query them without running iNasisi.
- [Local loading and binding](#local-loading-and-binding) connects an Acton handler to a Clojure function without installing a registry.
- [Entity types and invocation](#entity-types-and-invocation) follows a read from an Acton to its bound handler.
- [Versions and implementation resolution](#versions-and-implementation-resolution) compares a pinned Acton with a compatible upgrade.
- [Storage](#storage) restores an Acton from memory or a file and binds the trusted implementations again.
- [The function runtime](#the-function-runtime) follows a greeting from its EDN declaration to a running Clojure function. It also shows how to inspect dependencies, replace implementations in tests and check the declarations.
- [The entry point](#the-entry-point) explains how the command line selects the examples and restores the registry.
- [What the demo proves](#what-the-demo-proves) separates the working features from the planned integration.

## Run the demo

Run these commands from the noema project root. No database or running Garden is required.

| Command | Result |
| --- | --- |
| `clojure -M:demo` | All six examples, starting with the registry |
| `clojure -M:demo registry` | The Phase 1 registry summary |
| `clojure -M:demo bindings` | The Phase 2 local loading and binding summary |
| `clojure -M:demo types` | The Phase 3 invocation walkthrough |
| `clojure -M:demo versions` | The Phase 4 version walkthrough |
| `clojure -M:demo storage` | The Phase 5 storage walkthrough in memory |
| `clojure -M:demo storage target/storage.edn` | The same walkthrough using a persistent file |
| `clojure -M:demo functions` | The seven steps of the function walkthrough |
| `clojure -M:repl` | A REPL with the demo namespaces available |

### Source files

| File | What to look for |
| --- | --- |
| [demo/registry/entities.edn](../demo/registry/entities.edn) | The three entity declarations |
| [demo/noema/registry_demo.clj](../demo/noema/registry_demo.clj) | Loading, two immutable registries and the summary returned by `walkthrough` |
| [demo/noema/types_demo.clj](../demo/noema/types_demo.clj) | Acton and Activity schemas and the Acton invocation function |
| [demo/noema/storage_demo.clj](../demo/noema/storage_demo.clj) | Restore a publication and execute a specific release |
| [demo/noema/demo_impl.clj](../demo/noema/demo_impl.clj) | The executable implementations of `greet` and `format-greeting` |
| [demo/registry/fixtures.edn](../demo/registry/fixtures.edn) | The declarations that give the functions names, tags, inputs, outputs and dependencies |
| [demo/noema/runtime_demo.clj](../demo/noema/runtime_demo.clj) | The command-line entry point and printed walkthrough |
| [test/noema/demo_test.clj](../test/noema/demo_test.clj) | Checks for the registry summary and restoration of the previous registry |

The registry and binding examples pass immutable maps to each lookup. The function walkthrough uses `load!` to install a registry globally, then restores the previous registry when it finishes.

## The registry

See [Registry design](registry-design.md) for a complete lookup by name,
the role of each index, and runnable examples of version selection and
two publishers sharing the same function name.

### 1. Read the declarations

Open [entities.edn](../demo/registry/entities.edn). The file contains a vector of three maps. You can inspect or copy it without loading any Clojure namespace. The receiving application needs an EDN reader that understands keywords, sets and UUIDs. The file carries no executable code, credentials or live Garden state.

```edn
[{:id   #uuid "b8d442ea-5ed4-4497-ba88-dcafea102a4b"
  :name :travel
  :type :garden
  :tags #{:travel}}

 {:id   #uuid "236ef283-ab96-420e-920c-76cae907b640"
  :name :read
  :type :activity
  :tags #{:resources}}

 {:id   #uuid "43ee4dfa-5be6-497f-81b2-ff68da246ae1"
  :name :resources
  :type :acton
  :tags #{:resources}
  :activities #{:read}}]
```

#### The Travel Garden

| Field | Meaning in this example |
| --- | --- |
| `:id` | The stable identity. `#uuid` reads a native UUID. Using a fixed value keeps the identity stable across namespace reloads. This demo creates no account or cryptographic keys. |
| `:name` | An optional readable name. The registry resolves this keyword within its entity type. |
| `:type` | A keyword supplied by the application. Noema can index it without knowing how to build a Garden. |
| `:tags` | A set of keywords for grouping entities across types. The `#{…}` syntax denotes a set. |

The Garden descriptor lets us look up Travel. It contains no live resources, installed Actons or routing decisions.

#### The read Activity

`read-resource` has its own identity and the type `:activity`. The tag `:resources` will let us find it alongside an Acton that supports it. The example deliberately leaves out the full input, output and effect contract that iNasisi uses.

#### The Resources Acton

All three declarations use plain EDN keys. The Acton also has the iNasisi field `:activities`.

The Acton explicitly lists `:read`. Noema preserves that set. Reading it requires no separate relationship declaration. An Acton making a request can refer to an Activity and let iNasisi resolve the provider. A Bond describes a relationship between Gardens. There is only one Garden in this example.

### 2. Build and extend the registry

```clojure
(ns noema.registry-demo
  "Read portable EDN declarations and compare registries before and after adding Actons."
  (:require [noema.registry :as reg]))

(def declarations (reg/read-edn-entities "registry/entities.edn"))

(defn- acton? [entity]
  (= :acton (:type entity)))

(def registry (reg/entities->registry (remove acton? declarations)))
(def extended (reduce reg/register registry (filter acton? declarations)))

(def travel (reg/entity registry :travel))
(def read-resource (reg/entity registry :read))
(def resources (reg/entity extended :resources))
```

The namespace gives `noema.registry` the local alias `reg`. The demo alias puts `demo/` on the classpath, so `registry/entities.edn` resolves to the file above. The existing [reader](../src/noema/registry.cljc) parses EDN and checks that the top-level value is a vector.

The private predicate `acton?` lets the demo show two stages regardless of file order. First, `remove` leaves the Garden and Activity for `entities->registry`. Then `filter` selects the Actons and `reduce` registers each one in turn, starting with the first registry. For a single registry containing everything, use `(reg/entities->registry declarations)`.

The last three `def` forms give the loaded descriptors convenient REPL names. Edit the EDN file to change a declaration.

These examples supply fixed IDs so the lookups are reproducible. You can omit the ID when the declaration supplies a name. Registration then generates a fresh UUID in memory. Use `reg/publish!` to keep that UUID across runs. The [publication demo](../demo/README.md#two-publishers-one-name) shows how two developers can each name a function `:read` and run both in a combined registry.

Registration normalizes full UUID strings to UUID values, validates the descriptor, checks for conflicting identities and updates the appropriate indexes. The [specs](../src/noema/specs.cljc) describe the accepted shapes.

| Registry map | Key | Value |
| --- | --- | --- |
| `:entities` | UUID | Current entity map |
| `:versions` | UUID | Release string to descriptor, including historical releases |
| `:name->type->ids` | Local name | Map from entity type to a set of IDs |
| `:type->ids` | Type | Set of matching IDs |
| `:tag->ids` | Tag | Set of matching IDs |

A separate `:types` map holds the host’s trusted type definitions. Looking up `:travel` uses the name index to get the UUID, then uses that UUID to get the Garden. Looking up a UUID goes straight to the entity map.

If several types use the same name, supply the type as in `(reg/entity demo/extended :garden :travel)`. A name-only lookup raises an ambiguity error with the candidate types and IDs. The [demo guide](../demo/README.md#same-name-different-types) shows how to reproduce this. A function implementation is always resolved in the execution-function scope.

`register` returns a new registry. Both values remain available.

```text
registry                            extended
├── Travel Garden                   ├── Travel Garden
└── Read Resource Activity          ├── Read Resource Activity
                                    └── Resources Acton
```

Neither call changes the globally installed registry. Registering Resources makes its declaration discoverable. Installing the Acton into Travel, granting effects and routing requests are separate iNasisi operations.

### 3. Read the summary

```clojure
(defn walkthrough []
  (let [activity (reg/entity extended :read)]
    {:garden (:name (reg/entity extended (:id travel)))
     :same-activity-by-id-and-name? (= activity (reg/entity extended (:id read-resource)))
     :actons-before (mapv :name (reg/of-type registry :acton))
     :actons-after (mapv :name (reg/of-type extended :acton))
     :resource-entities (sort (map :name (reg/tagged extended :resources)))
     :declared-activities (:activities (reg/entity extended :resources))}))
```

`let` binds the result of the first lookup to the local name `activity`. The rest of the function constructs and returns a map. The command-line entry point prints it.

```clojure
{:garden :travel,
 :same-activity-by-id-and-name? true,
 :actons-before [],
 :actons-after [:resources],
 :resource-entities
 (:read :resources),
 :declared-activities #{:read}}
```

| Result key | How the expression works |
| --- | --- |
| `:garden` | `(:id travel)` extracts the UUID. `reg/entity` retrieves the descriptor. Applying `:name` to that map returns its readable name. Keywords work as lookup functions in Clojure. |
| `:same-activity-by-id-and-name?` | `=` compares the Activity fetched by keyword with the one fetched by UUID. |
| `:actons-before` | `reg/of-type` queries the original registry. `mapv` extracts the names into a vector. It is empty because that registry has no Acton. |
| `:actons-after` | The same query against `extended` returns the Resources Acton. |
| `:resource-entities` | `reg/tagged` finds both types. `map` extracts their names and `sort` gives predictable display order because sets have no guaranteed iteration order. |
| `:declared-activities` | The final lookup reads the Acton's own `:activities` set. It tells us what the Acton advertises. It cannot tell us whether Travel currently serves it. |

### 4. Try the lookups in a REPL

At the bottom of the file, `(comment …)` holds forms you can evaluate individually in your editor. Loading the namespace skips them. From a separate REPL, use the aliases below to refer to the same Vars.

```clojure
(require '[noema.registry-demo :as demo]
         '[noema.registry :as reg])

(demo/walkthrough)
(count (:entities demo/registry))  ; 2
(count (:entities demo/extended))  ; 3

(reg/entity demo/extended :resources)
(reg/of-type demo/extended :activity)
(reg/tagged demo/extended :resources)

;; Examine the name index directly.
(get-in demo/extended [:name->type->ids :travel :garden])

;; A duplicate registration fails without modifying either registry.
(try
  (reg/register demo/extended demo/resources)
  (catch clojure.lang.ExceptionInfo e
    (ex-data e)))
```

Try changing a tag in `demo/registry/entities.edn`. Evaluate `(require 'noema.registry-demo :reload)` and run `(demo/walkthrough)` again. Reloading rebuilds both registry values from the declarations.

## Local loading and binding

Run `clojure -M:demo bindings`. The [Phase 2 example](../demo/noema/runtime_demo.clj) uses a local registry throughout.

1. `(reg/load-registry ["registry/video.edn"])` reads [two declarations](../demo/registry/video.edn). The Acton names its handler `:read`. The function receives a UUID in memory. A published file would supply its saved UUID.
2. `(reg/bind-sources data '[noema.video])` scans the public Vars of the [trusted namespace](../demo/noema/video.clj). It matches `:id :read` against the execution function. It returns a registry with the Var attached. The original data remains available.
3. The demo reads the Acton's `[:behavior :handler]`, resolves that name to the function UUID and calls `exec` with the local registry. This example handles the Acton fields in the demo code. Noema itself only needs the function reference.
4. The summary shows the handler, the bound implementation’s metadata and the function result.

```clojure
{:handler :read
 :implementation {:id :read
                  :impl :video
                  :version "1.0.0"}
 :result {:video "clip.mp4"}}
```

The optional implementation ID and version let a host inspect which function it bound. The unversioned example has a single matching Var. Phase 4 uses metadata to distinguish multiple releases. Loading with `(reg/load-registry paths namespaces)` combines the first two steps. Passing an empty namespace list requests binding and fails if a function has no implementation. Omit the second argument to inspect declarations alone.

## Entity types and invocation

Run `clojure -M:demo types` or evaluate this in a fresh demo REPL.

```clojure
(require '[noema.types-demo :as demo]
         '[noema.registry :as reg]
         '[noema.exec :as exec])

(def local
  (-> (reg/load-registry ["registry/activities.edn" "registry/video.edn"])
      demo/register-types
      (reg/bind-sources '[noema.video])))

(reg/entity local :activity :read-resource)
(exec/invoke local :acton :resources
             {:activity :read-resource :resource {:video "clip.mp4"}})
;; => {:video "clip.mp4"}
```

1. The host loads three entities. The Activity describes the read, the Acton lists the supported Activity and names its handler, and the execution function describes that handler.
2. [register-types](../demo/noema/types_demo.clj) registers two definitions using `reg/register-type`. Each predicate checks descriptors of its own type, including those already loaded. Registration returns a new registry. Invalid descriptors raise `:invalid-entity`.
3. The Activity definition omits `:invoke`. It can be queried. Calling `(exec/invoke local :activity :read-resource {})` raises `:not-invocable`.
4. The Acton definition supplies `invoke-acton`. It receives the resolved Acton and the request, checks the requested Activity against `:activities`, and calls `exec/exec` with the declared handler and resource.
5. The nested call inherits the local registry. Every registry starts with the `:execution-function` type. Its invocation function calls the bound Var with one argument. The returned video map travels back to the caller.

The example checks the shape of the declarations and the Acton's supported Activities. It does not install an Acton in a Garden or authorize access to real resources. The [type tests](../test/noema/types_test.clj) cover isolation, schema errors, publication, merges and invocation by UUID.

## Versions and implementation resolution

Run `clojure -M:demo versions`. The [walkthrough](../demo/noema/versions_demo.clj)
uses one Activity, two releases of the same Acton and two releases of its
handler. The declarations are in [versions.edn](../demo/registry/versions.edn).

1. Register the Acton type with `:versioning :version` and load release 1.0.0.
2. Call `(reg/resolve-version initial :acton :resources "^1.0.0")`. The returned
   map records the Acton UUID, type, requested range and exact version 1.0.0.
3. Register 1.1.0. The Acton keeps its UUID. The original selection still refers
   to 1.0.0. Resolving the same range again now selects 1.1.0.
4. Bind the two trusted video Vars. Each Acton names an exact handler version
   in `:behavior`. That function's `:implementation` names the corresponding
   Var through its metadata.
5. Call both Actons with the same request in the same updated registry.

| Selection | Acton | Handler | Implementation | Result |
| --- | --- | --- | --- | --- |
| Saved pin | 1.0.0 | 1.0.0 | 1.0.0 | Video |
| Available upgrade | 1.1.0 | 1.1.0 | 1.2.0 | Video and metadata |

The host keeps the original pin until it chooses to upgrade. An unavailable
release fails lookup. The registry never substitutes another release for an
exact pin. The [version tests](../test/noema/version_test.clj) also publish
and reload the entries, restore a pin from EDN, check incompatible versions
and show how live Garden revisions advance separately.

## Storage

Run `clojure -M:demo storage target/storage.edn` twice. The second invocation
starts a fresh JVM. The [example](../demo/noema/storage_demo.clj) uses a new
in-memory store whenever you omit the file path.

1. For a new store, `reg/publish!` reads the Activity and both releases of
   the Acton and function from the demo declarations. Noema assigns three
   UUIDs. Each pair of releases shares one UUID, giving five stored maps.
2. `reg/restore` reads those maps through the [storage port](../src/noema/storage/port.clj)
   and rebuilds the indexes. A missing ID in a publication is an error.
   This prevents a reload from silently assigning a different identity.
3. `types/register-types` validates the Activity and Acton declarations.
   The host chooses `noema.video` and `noema.versions-demo` as trusted
   namespaces. `reg/bind-sources` matches the Vars to each function release.
4. The example requests Acton version `"1.0.0"` explicitly. Its handler
   returns only the video, even with version `"1.1.0"` available.
   The caller can also keep a resolved pin from Phase 4 and reuse it after
   restoring the registry.

The Acton UUID will vary with each new publication. Both invocations using
the same file should print the same map.

```clojure
{:id #uuid "880f68aa-7c75-4319-902b-a76c5108dccb"
 :version "1.0.0"
 :result {:video "clip.mp4"}}
```

The [storage tests](../test/noema/storage_test.clj) also save an already bound
registry with `reg/save!`, restore it and reuse a prior pin. The tests exercise
the same publication rules against both adapters, including failed writes
and independent publishers that each declare `:read`.

## The function runtime

### The two implementations

Open [demo_impl.clj](../demo/noema/demo_impl.clj). This is the entire executable part of the greeting example.

```clojure
(ns noema.demo-impl
  "Greeting functions shared by the runtime walkthrough and tests."
  (:require [noema.exec :as exec]))

(defn ^{:id :format}
  format-greeting
  [{:keys [name]}]
  {:message (str "hello, " name)})

(defn ^{:id :greet}
  greet
  [arg]
  (exec/exec :format arg))
```

`format-greeting` takes a single map. The argument form `[{:keys [name]}]` extracts the value under `:name` into a local variable called `name`. The expression `(str "hello, " name)` creates the string and the function wraps it in a result map.

`^{:id :format}` attaches metadata to the Var created by `defn`. A Var holds the current value associated with a name in a namespace. The `#'` reader syntax gives you the Var itself, so you can inspect its metadata.

```clojure
(require '[noema.demo-impl :as impl])

(impl/format-greeting {:name "Ada"})
;; => {:message "hello, Ada"}

(:id (meta #'impl/format-greeting))
;; => :format
```

`greet` forwards its entire argument map to `exec/exec` using the keyword `:format`. The registry must know how to resolve that name. Calling `format-greeting` directly requires no registry.

### The two function declarations

[fixtures.edn](../demo/registry/fixtures.edn) contains a vector of two maps. Each function declares a local name. Loading the file assigns each function a UUID. The Var metadata uses the local name so neither developer has to copy a UUID into code.

```clojure
[{:name     :greet
  :type     :execution-function
  :tags     #{:hello :query}
  :docs     "Greet someone by name."
  :context  [:name]
  :response [:message]
  :deps     #{:format}}

 {:name     :format
  :type     :execution-function
  :tags     #{:hello :internal}
  :docs     "Format a greeting string."
  :context  [:name]
  :response [:message]
  :deps     #{}}]
```

The top-level `:name` identifies the function, either `:greet` or `:format`.
Inside `:context`, `:name` identifies an input field, such as the string
`"Ada"` in `{:name "Ada"}`. Both declarations produce `:message`. Both carry `:hello`. Their differences explain three later results.

- `greet` also carries `:query`. Its dependency set names `:format`.
- `format` carries `:internal`. Its empty set `#{}` means it declares no dependencies.
- `:docs` describes each function. The context and response keys supply information for the graph. The current `exec` does not validate the argument or result against those declarations.

### Follow the seven printed steps

The following REPL snippets build on one another. Run them in order in a fresh REPL. The example saves the current registry at the start and restores it at the end. If you only want the printed walkthrough, `clojure -M:demo functions` handles that automatically.

#### Step 1. Load the declarations and bind the Vars

```clojure
(require '[noema.registry :as reg]
         '[noema.demo-impl :as impl]
         '[noema.graph :as graph]
         '[noema.query :as q]
         '[noema.topo :as topo]
         '[noema.exec :as exec]
         '[noema.rules :as rules]
         '[noema.check :as check])

(def previous (reg/current))
(def functions (reg/load! ["registry/fixtures.edn"] '[noema.demo-impl]))

(keys (:name->type->ids functions))
(:impl (reg/entity :greet))
;; => #'noema.demo-impl/greet

(defn name-for [id] (:name (reg/entity functions id)))
(set (map name-for (get-in functions [:tag->ids :hello])))
;; => #{:greet :format}
```

The quote on `'[noema.demo-impl]` passes a vector of namespace symbols as data. The [registry loader](../src/noema/registry.cljc) reads the EDN, builds the registry, requires the named namespaces and scans their public Vars. It uses `meta` to find `:id`, matches each implementation to a function and stores the Var in `:impl`. Loading fails if a required implementation is missing or a binding has no matching function.

`load!` installs and returns the registry. This makes the shorter one-argument form of `reg/entity` work. By contrast, the earlier `reg/entity demo/extended …` selects its registry explicitly.

#### Step 2. Build and query the function graph

```clojure
(def g (graph/build-graph functions))
(count (:edges g))  ; 9
(set (map name-for (q/consumers-of g :name)))     ; #{:format :greet}
(set (map name-for (q/producers-of g :message)))  ; #{:format :greet}
(def format-id (reg/resolve-id functions :format))
(set (map name-for (q/blast-radius g format-id))) ; #{:greet}
(mapv (comp name-for second) (topo/topological-order g)) ; [:format :greet]
```

The [graph builder](../src/noema/graph.cljc) derives nine directed edges from the two declarations.

| Edge label | From `greet` | From `format` | Count |
| --- | --- | --- | --- |
| `depends-on` | `:format` | — | 1 |
| `consumes` | `:name` | `:name` | 2 |
| `produces` | `:message` | `:message` | 2 |
| `tagged` | `:hello`, `:query` | `:hello`, `:internal` | 4 |

In the banner, `G=(V,E,λ)` describes a graph with vertices, edges and labels. Noema stores the vertices and edges plus `:in` and `:out` indexes. The [query functions](../src/noema/query.cljc) follow those indexes by edge label.

The demo prints function vertices using this expression.

```clojure
(into #{}
      (comp (filter #(= :fn (first %)))
            (map (comp name-for second)))
      (keys (:vertices g)))
```

Each function vertex has a `:vertex-id` pair `[:fn uuid]` and an `:id` containing the entity UUID. The demo extracts each UUID with `second` and looks up the corresponding local name for display.

`blast-radius` follows incoming dependency edges transitively. A change to `format` can affect `greet`. [Topological ordering](../src/noema/topo.cljc) puts the dependency first and reports a cycle if no valid ordering exists. Neither query invokes a function.

#### Step 3. Execute by name

```clojure
(exec/exec :greet {:name "Ada"})
;; => {:message "hello, Ada"}
```

```text
:greet
  → resolve #'noema.demo-impl/greet
  → call greet with {:name "Ada"}
  → greet calls exec with :format and the same map
  → resolve #'noema.demo-impl/format-greeting
  → return {:message "hello, Ada"}
```

[exec.clj](../src/noema/exec.clj) looks up the entity, selects an injected implementation if present, otherwise uses its stored Var, and calls it with one argument. It reports an unknown ID or missing implementation and wraps an implementation exception with the failing ID.

The declaration of `:deps` explains the dependency to the graph. The explicit call inside `greet` causes the second function to run. This demo does not record Garden execution history.

**Nested calls.** The three-argument form `(exec/exec functions id arg)` selects a registry for the call. When `greet` uses the two-argument form to call `format`, it inherits that registry. A top-level two-argument call uses `reg/current`.

#### Step 4. Temporarily replace a Var

```clojure
(with-redefs [impl/format-greeting
              (fn [_] {:message "STUB from with-redefs"})]
  (exec/exec :greet {:name "Ada"}))
;; => {:message "STUB from with-redefs"}

(exec/exec :greet {:name "Ada"})
;; => {:message "hello, Ada"}
```

The registry holds a Var. `with-redefs` temporarily changes its root value, so the existing registry sees the replacement. The underscore marks the unused argument. Clojure restores the original value when the block exits. Other threads can observe this change while it is active.

#### Step 5. Override one function through the argument map

```clojure
(exec/exec :greet
           {:name "Ada"
            :inject
            {:format
             (fn [_] {:message "STUB from inject"})}})
;; => {:message "STUB from inject"}
```

At each call, `exec` checks `(get-in arg [:inject id])`. The override targets `format`, so the outer call runs the real `greet`. It forwards the argument map unchanged, making the override visible to the nested call. The Var stays untouched. This is a trusted testing mechanism. Public callers should never supply executable overrides.

#### Step 6. Select declarations with a rule

```clojure
(let [!matched (atom [])]
  (rules/apply-rules!
   functions
   [{:select
     {:all  [:hello]
      :none [:internal]}
     :then
     (fn [e] (swap! !matched conj (:name e)))}])
  @!matched)
;; => [:greet]
```

The [rules engine](../src/noema/rules.cljc) uses the tag index to select entities. Both functions carry the required tag. The exclusion removes `format` because it is internal. The `then` function receives the remaining entity map and collects its name. No greeting is executed.

`atom` holds a vector. The `!` in `!matched` is a naming convention. `swap!` updates the atom by applying `conj` to the current vector and the next name. `@!matched` reads the final vector.

#### Step 7. Check the declarations against the source

```clojure
(def report (check/check-paths ["demo/registry/fixtures.edn"]
                              ["demo/noema/demo_impl.clj"]))
(:errors report)
;; => []

;; The checker assigns UUIDs within this run for ID-free declarations.
(def checks (group-by :name (:entities report)))
(def greeting (first (:greet checks)))
(= #{(:id (first (:format checks)))} (:direct greeting) (:expanded greeting))
;; => true
(:missing greeting)
;; => #{}

;; Restore the registry saved in step 1.
(reg/install! previous)
```

The [static checker](../src/noema/check.cljc) reads source forms without running the functions. It checks descriptor shape, conflicting IDs or names, function declarations without matching source metadata, source IDs without matching declarations and missing dependencies.

| Report field | Meaning for a longer chain `A → B → C → D` |
| --- | --- |
| `:direct` | A directly names B. |
| `:expanded` | A depends on B, C and D when all declarations are followed. |
| `:missing` | If C names D but D has no declaration, D appears here. |

The demo prints the expanded entities, source references and errors using `select-keys`. An empty error vector means those checks passed. It cannot establish that the Clojure function body behaves as described.

## The entry point

[deps.edn](../deps.edn) adds `demo/` to the classpath for the `:demo` alias and starts `noema.runtime-demo`. That is why `load!` can use the classpath path `registry/fixtures.edn` while the static checker uses file paths starting with `demo/`. The `:repl` alias includes the examples too.

The namespace requires the registry, graph, queries, dependency ordering, execution, rules and static checker used above. It also loads the demo namespaces. `defn-` makes the display helpers private. `banner` prints section headings and `show` prints a label followed by a formatted value.

```clojure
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
```

`[& [section path]]` takes the section name and an optional file path for the storage example. An unsupported section raises an exception. With no section, all six examples run. Only the function example installs a global registry, so only that branch needs a `try` with `finally`. Restoration runs even when a step throws.

## What the demo proves

| Working in this example | Still outside this example |
| --- | --- |
| Read EDN descriptors, resolve UUIDs and names, query by type and tag | Validate full iNasisi contracts through the existing adapters |
| Discover annotated function Vars, invoke by name and substitute test implementations | Invoke Tools through the iNasisi effector gate |
| Inspect the existing function graph and dependencies | Derive the live Garden's available Activities and routes |
| Restore registry descriptors from memory or EDN and rebind trusted code | Persist live Garden state or authorize access across Gardens |

The function graph selects execution functions in a mixed registry. It resolves local names to function UUIDs.

The intended iNasisi example will follow a resource read through the Garden's active Activity route, the Acton receptor and behavior, the authorized effector, the Tool and its implementation. The existing iNasisi runtime owns installation, grants and execution history. The demo invokes a local handler with sample data.

For a quick regression check, run `clojure -M:test` and `bb check`. The [demo tests](../test/noema/demo_test.clj) assert the registry summary and restoration of the installed registry. The [registry tests](../test/noema/registry_test.clj) cover binding, execution, overrides, graph queries and rules.
