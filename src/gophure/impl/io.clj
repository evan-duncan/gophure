(ns gophure.impl.io
  "JVM terminal and file helpers for the command line and the browser."
  (:import (java.nio.file FileAlreadyExistsException Files OpenOption Paths StandardOpenOption)))

(defn then
  "Call f with x. Node's version waits for x when it is a Promise."
  [x f]
  (f x))

(defn utf8 [^bytes body]
  (String. body "UTF-8"))

(defn write-stdout [^bytes body]
  (.write System/out body)
  (.flush System/out))

(defn save!
  "Write body to a new file at path. Throws if the file already exists."
  [path ^bytes body]
  (try
    (Files/write (Paths/get path (make-array String 0)) body
                 ^"[Ljava.nio.file.OpenOption;"
                 (into-array OpenOption [StandardOpenOption/CREATE_NEW]))
    (catch FileAlreadyExistsException _
      (throw (ex-info (str path " already exists, not overwriting") {:path path})))))

(defn prompt-loop
  "Call (step state line) with `line`, then with each line read from stdin,
  until EOF or until step returns nil. An exception in step is printed and
  the state is kept."
  [prompt step state line]
  (loop [state state
         line  line]
    (when (and state line)
      (let [state (try (step state line)
                       (catch Exception e
                         (println "Error:" (or (ex-message e) e))
                         state))]
        (when state
          (print prompt)
          (flush)
          (recur state (read-line)))))))
