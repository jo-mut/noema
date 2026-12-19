(ns noema.storage.port)

(defprotocol Storage
  "One store holds one publisher's declarations, including historical releases."
  (read-descriptors [store]
    "Return a consistent vector of descriptors, or [] for a new store.")
  (update-descriptors! [store change]
    "Atomically apply change to the current vector. It returns [descriptors result].
    Commit the new descriptors before returning result. On failure keep the old data."))
