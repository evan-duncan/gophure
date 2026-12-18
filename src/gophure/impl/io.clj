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
  "Write body to a new file at path. Throws if the file already exists,
  unless overwrite is true."
  ([path body] (save! path body false))
  ([path ^bytes body overwrite]
   (try
     (Files/write (Paths/get path (make-array String 0)) body
                  ^"[Ljava.nio.file.OpenOption;"
                  (into-array OpenOption (if overwrite
                                           [StandardOpenOption/CREATE StandardOpenOption/TRUNCATE_EXISTING StandardOpenOption/WRITE]
                                           [StandardOpenOption/CREATE_NEW])))
     (catch FileAlreadyExistsException _
       (throw (ex-info (str path " already exists, not overwriting") {:path path}))))))

(defn home-file
  "The path of name in the user's home directory."
  [name]
  (str (System/getProperty "user.home") "/" name))

(defn read-file
  "The text of the file at path, or nil when there is none."
  [path]
  (when (.exists (java.io.File. ^String path)) (slurp path)))

(defn append!
  "Add text to the end of the file at path, creating it if needed."
  [path text]
  (spit path text :append true))

(defn- terminal?
  "True when stdin and stdout are a terminal. Java 22 and later give a
  console even when they are not, and say so with isTerminal."
  []
  (when-let [c (System/console)]
    (try (boolean (clojure.lang.Reflector/invokeInstanceMethod c "isTerminal" (object-array 0)))
         (catch IllegalArgumentException _ true))))

(defn page!
  "Show text, through $PAGER (default `less -FX`) when on a terminal. Without
  a terminal, or when the pager cannot run, print it."
  [^String text]
  (if-not (terminal?)
    (do (print text) (flush))
    (let [p (-> (ProcessBuilder. ["sh" "-c" (or (System/getenv "PAGER") "less -FX")])
                (.redirectOutput java.lang.ProcessBuilder$Redirect/INHERIT)
                (.redirectError java.lang.ProcessBuilder$Redirect/INHERIT)
                (.start))]
      ;; The pager may quit before reading everything.
      (try (with-open [in (.getOutputStream p)] (.write in (.getBytes text "UTF-8")))
           (catch java.io.IOException _ nil))
      (when (= 127 (.waitFor p))
        (print text)
        (flush)))))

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
