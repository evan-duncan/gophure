(ns gophure.impl.io
  "Node.js terminal and file helpers for the command line and the browser."
  (:require ["child_process" :as child-process]
            ["fs" :as fs]
            ["os" :as os]
            ["readline" :as readline]))

(defn then
  "Call f with x once x resolves. x may be a Promise or a plain value.
  Returns a Promise."
  [x f]
  (.then (js/Promise.resolve x) f))

(defn utf8 [body]
  (.toString body "utf8"))

(defn write-stdout [body]
  (.write js/process.stdout body))

(defn save!
  "Write body to a new file at path. Throws if the file already exists,
  unless overwrite is true."
  ([path body] (save! path body false))
  ([path body overwrite]
   (try
     (fs/writeFileSync path body #js {:flag (if overwrite "w" "wx")})
     (catch :default e
       (throw (if (= "EEXIST" (.-code e))
                (ex-info (str path " already exists, not overwriting") {:path path})
                e))))))

(defn home-file
  "The path of name in the user's home directory."
  [name]
  (str (os/homedir) "/" name))

(defn read-file
  "The text of the file at path, or nil when there is none."
  [path]
  (when (fs/existsSync path) (fs/readFileSync path "utf8")))

(defn append!
  "Add text to the end of the file at path, creating it if needed."
  [path text]
  (fs/appendFileSync path text))

(defn page!
  "Show text, through $PAGER (default `less -FX`) when on a terminal. Without
  a terminal, or when the pager cannot run, print it."
  [text]
  (if-not (and js/process.stdin.isTTY js/process.stdout.isTTY)
    (print text)
    (let [r (child-process/spawnSync (or js/process.env.PAGER "less -FX")
                                     #js {:input text :stdio #js ["pipe" "inherit" "inherit"] :shell true})]
      (when (or (.-error r) (= 127 (.-status r)))
        (print text)))))

(defn- error-message [e]
  ;; A refused connection to localhost is an AggregateError with no message.
  (or (not-empty (ex-message e)) (.-code e) (str e)))

(defn prompt-loop
  "Call (step state line) with `line`, then with each line read from stdin,
  until EOF or until step returns nil. An error in step is printed and the
  state is kept."
  [prompt step state line]
  (let [rl    (readline/createInterface #js {:input js/process.stdin})
        ;; The async iterator buffers lines that arrive while a step runs.
        lines (.call (unchecked-get rl js/Symbol.asyncIterator) rl)]
    ((fn run [state line]
       (-> (then nil #(step state line))
           (.catch (fn [e]
                     (println "Error:" (error-message e))
                     state))
           (.then (fn [state]
                    (if state
                      (do (.write js/process.stdout prompt)
                          (.then (.next lines)
                                 #(if (.-done %) (.close rl) (run state (.-value %)))))
                      (.close rl))))))
     state line)))
