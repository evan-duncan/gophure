(ns gophure.server
  "A Gopher server that serves a directory tree. Platform file and socket
  access lives in gophure.impl.server (.clj for the JVM, .cljs for Node)."
  (:require [clojure.string :as str]
            [gophure.gopher :as gopher]
            [gophure.impl.server :as impl]))

(defn- item-type [path]
  (cond (impl/dir? path)                                     \1
        (re-find #"(?i)\.gif$" path)                         \g
        (re-find #"(?i)\.(png|jpe?g|bmp|webp|tiff?)$" path)  \I
        (impl/text? path)                                    \0
        :else                                                \9))

(defn- resolve-selector
  "Map a selector to a path under root, or nil when it is missing or would
  escape root (via .. or a symlink)."
  [root selector]
  (when-let [real (impl/real-path (str root "/" (str/replace selector #"^/+" "")))]
    (when (or (= real root) (str/starts-with? real (str root "/")))
      real)))

(defn- menu [root dir {:keys [host port]}]
  (str (str/join
        (for [name  (impl/list-dir dir)
              :when (not (str/starts-with? name "."))
              :let  [path (str dir "/" name)]]
          (gopher/menu-line {:type     (item-type path)
                             :display  name
                             :selector (subs path (count root))
                             :host     host
                             :port     port})))
       ".\r\n"))

(defn- error [msg]
  (str (gopher/menu-line {:type \3 :display msg :selector "" :host "error.host" :port 1})
       ".\r\n"))

(defn- respond
  "What to send for a request line: a string, or {:file path}."
  [root request opts]
  ;; Anything after a tab is a search query; a directory has nothing to search.
  (let [path (resolve-selector root (first (str/split request #"\t")))]
    (cond (nil? path)       (error "Not found")
          (impl/dir? path)  (menu root path opts)
          :else             {:file path})))

(defn start
  "Serve directory `root` over Gopher. `host` and `port` are what menus
  advertise; port 0 picks a free port. Returns the server: .close it to stop.
  On the JVM it is a ServerSocket, already listening. On Node it is a
  net.Server: wait for its \"listening\" event before reading its port."
  [root {:keys [host port] :or {host "localhost" port gopher/default-port}}]
  (let [root (or (impl/real-path (str root))
                 (throw (ex-info "No such directory" {:root root})))]
    (impl/listen port (fn [request bound-port]
                        (respond root request {:host host :port bound-port})))))
