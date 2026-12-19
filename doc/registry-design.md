# Registry design

**Address an entity by name within a scope. Keep its UUID when the reference
must survive a change of scope.** To keep using a specific release, keep
the UUID and the resolved version together.

A developer can write `:send-message` without coordinating names with
every other developer. The registry answers two separate questions.
Which entity does this name refer to here? Which release of that entity
should run?

## From an EDN declaration to a registered entity

A developer gives a messaging function the local name `:send-message`
in the declaration’s `:name` field.

```edn
[{:name     :send-message
  :type     :execution-function
  :version  "1.0.0"
  :tags     #{:communication}
  :context  [:message :recipient]
  :response [:message-id]}]
```

The declaration describes what a caller supplies and receives. During
registration, Noema validates the declaration and assigns a UUID if the
developer omitted it. Suppose the function receives the following UUID.
Here are two parts of the resulting registry.

```edn
{:entities
 {#uuid "236ef283-ab96-420e-920c-76cae907b640"
  {:id       #uuid "236ef283-ab96-420e-920c-76cae907b640"
   :name     :send-message
   :type     :execution-function
   :version  "1.0.0"
   :tags     #{:communication}
   :context  [:message :recipient]
   :response [:message-id]}}

 :name->type->ids
 {:send-message
  {:execution-function
   #{#uuid "236ef283-ab96-420e-920c-76cae907b640"}}}}
```

The UUID appears in three places for three reasons.

1. The outer key in `:entities` lets the registry retrieve a descriptor directly.
2. The descriptor carries its own `:id` so it keeps its identity when passed
   to another registry or saved as EDN.
3. The name index points to that same UUID. Looking up the name and looking
   up the UUID lead to the same descriptor.

Loading the original declaration into a fresh registry can generate a different
UUID. To preserve identity across restarts, retain the assigned IDs with the
published declarations. The text `:send-message` alone cannot reproduce a UUID.

## What the registry contains

| Registry field | How it is organized | Question it answers |
| --- | --- | --- |
| `:types` | Type → trusted type definition | How does the host validate or invoke this type? |
| `:entities` | UUID → current descriptor | What is the current definition of this entity? |
| `:versions` | UUID → version string → descriptor | What did release `"1.0.0"` declare? |
| `:name->type->ids` | Name → type → set of UUIDs | Which entities here are called `:send-message`? |
| `:type->ids` | Type → set of UUIDs | Which current entities are execution functions? |
| `:tag->ids` | Tag → set of UUIDs | Which current entities are tagged `:communication`? |

For a versioned entity, `:entities` holds the latest stable release.
`:versions` keeps every release, including that one. A prerelease can be
looked up by exact version before any stable release exists. For a revisioned
entity, `:entities` keeps the latest accepted revision. Type and tag queries
follow the current descriptors, so a tag removed in a new stable release
stops matching the current entity.

Registration returns a new registry value. Noema derives the indexes from the
descriptors. Developers write the declarations once and can keep the earlier
registry value if they still need it.

## Follow a lookup by name

Start `clojure -M:repl` in the Noema project root. Run the Clojure blocks in
order. This example lets Noema assign the UUID, so yours will vary.

```clojure
(require '[noema.registry :as reg]
         '[noema.exec :as exec])

(def message-v1
  {:name :send-message :type :execution-function :version "1.0.0"
   :tags #{:communication} :context [:message :recipient]
   :response [:message-id]})

(def registry (reg/entities->registry [message-v1]))
(def function-id (reg/resolve-id registry :execution-function :send-message))

(get-in registry [:name->type->ids :send-message :execution-function])
;; => a set containing the single UUID held in function-id

(= (reg/entity registry :execution-function :send-message)
   (reg/entity registry function-id)
   (get-in registry [:entities function-id]))
;; => true
```

The caller supplies the registry, which sets the scope. The name narrows the
search to `:send-message`. The type selects the execution functions with that
name. With one candidate, Noema uses its UUID to fetch the current descriptor.
A caller that already holds the UUID can skip the name index.

| Lookup situation | Result of `reg/entity` |
| --- | --- |
| No matching entity | `nil` |
| One UUID for the name across all types | The current descriptor, if available |
| Both an Activity and a function use `:read` | Supply the type to select one, for example `(reg/entity registry :activity :read)` |
| Two functions use `:read` after a merge | Even a typed name is ambiguous. Use the original scope or the intended UUID |

## Keep the identity while selecting a release

Suppose version 1.1.0 adds a timestamp to the response. A caller that chose
1.0.0 earlier can keep its original selection.

```clojure
(def pin (reg/resolve-version registry :execution-function :send-message "^1.0.0"))
(def updated
  (reg/register registry
                (assoc message-v1 :version "1.1.0" :response [:message-id :sent-at])))

(= function-id (:id pin) (reg/resolve-id updated :execution-function :send-message))
;; => true

(mapv #(select-keys (reg/entity updated %) [:version :response])
      [:send-message function-id pin])
;; => [{:version "1.1.0" :response [:message-id :sent-at]}
;;     {:version "1.1.0" :response [:message-id :sent-at]}
;;     {:version "1.0.0" :response [:message-id]}]
```

Both the bare name and the bare UUID follow the current release. The pin
includes the exact version, so the final lookup goes to `:versions` under the
same UUID and `"1.0.0"`. Adding a release leaves the name index with one UUID.
The host can resolve the requested range again when it wants to upgrade.

## Why the name index holds a set of UUIDs

Two publishers independently chose `:read`. The [video declaration](../demo/registry/video.edn)
promises `[:video]`. The [metadata declaration](../demo/registry/metadata.edn)
promises `[:metadata]`. These are different capabilities, each with its own
UUID. A person or an AI orchestrator can inspect `:docs`, `:context` and
`:response` to decide which one fits the request.

Within one local registry, registration rejects different UUIDs for the
same name and type. Combining independent registries deliberately preserves
both publishers' identities. A set keeps each UUID once, even when it has
several releases.

```clojure
(def video (reg/load-registry ["registry/video.edn"] '[noema.video]))
(def metadata-reader (reg/load-registry ["registry/metadata.edn"] '[noema.metadata]))
(def reader-ids (mapv #(reg/resolve-id % :execution-function :read)
                      [video metadata-reader]))
(def combined (reg/merge-registries video metadata-reader))

(= (set reader-ids) (get-in combined [:name->type->ids :read :execution-function]))
;; => true

(try (reg/entity combined :execution-function :read)
     (catch clojure.lang.ExceptionInfo e (:error (ex-data e))))
;; => :ambiguous-name

(mapv #(:response (reg/entity combined %)) reader-ids)
;; => [[:video] [:metadata]]

(def request {:resource {:video "clip.mp4" :metadata {:duration 12}}})
(mapv #(exec/exec combined % request) reader-ids)
;; => [{:video "clip.mp4"} {:metadata {:duration 12}}]
```

The example binds each publisher's code and resolves its handler locally
before merging. The two calls then use those UUIDs in the combined registry.
Reversing the merge order would leave the same two choices. An ambiguous
lookup reports the candidates in `:candidates` on the exception data.

## How a Clojure function connects to an entity

In [video.clj](../demo/noema/video.clj), the Clojure function is called
`read-video`. Its metadata includes `^{:id :read :impl :video :version "1.0.0"}`.
The public name a caller uses is `:read`.

| Where the value appears | Meaning today |
| --- | --- |
| EDN descriptor `:id` | The entity's UUID |
| EDN descriptor `:name` | The local name, here `:read` |
| Var metadata `:id :read` | A reference to resolve in this registry's execution functions. A UUID is also accepted |
| Var metadata `:name` | Clojure's own symbol, here `read-video` |
| Var metadata `:impl` and `:version` | Optional selectors that distinguish implementations |

The current loader discovers annotated Vars by `:id`. It does not infer a
public name from the Clojure function symbol. A versioned declaration normally
matches the same implementation version. An explicit `:implementation` can
select a different one, as in the [version walkthrough](demo-walkthrough.md#versions-and-implementation-resolution).

## What survives a restart

For a registry to be reconstructed, the host needs the published descriptors
with UUIDs and all releases it intends to use. It can rebuild the indexes,
register trusted type definitions and bind executable Vars again. To resume
a specific release, the host also retains the resolved pin.

The [storage demo](demo-walkthrough.md#storage) shows the current adapters.
In iNasisi, the runtime decides what to retain. The `:send-message` declaration
describes the function's inputs and outputs. Message contents, recipients,
grants and execution history belong to the runtime. Finding a function in a
registry gives the caller its definition. The runtime still checks permission
to send a message.
