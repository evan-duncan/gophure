(ns gophure.server
  "A Gopher server that serves a directory tree."
  (:require [clojure.string :as str]
            [gophure.gopher :as gopher]
            #?@(:clj  [[clojure.java.io :as io]]
                :cljs [["fs" :as fs]
                       ["net" :as net]]))
  #?(:clj (:import (java.io ByteArrayOutputStream IOException InputStream)
                   (java.net ServerSocket Socket SocketException)
                   (java.nio.file LinkOption Paths))))

;; Platform file system access. Paths are strings so the logic below is shared.

#?(:clj (def ^:private no-links (make-array LinkOption 0)))

(defn- real-path
  "The canonical path of p, or nil when it does not exist or is invalid."
  [p]
  #?(:clj  (try (str (.toRealPath (Paths/get p (make-array String 0)) no-links))
                (catch Exception _ nil))
     :cljs (try (fs/realpathSync p) (catch :default _ nil))))

(defn- dir? [p]
  #?(:clj  (.isDirectory (io/file p))
     :cljs (.isDirectory (fs/statSync p))))

(defn- list-dir [p]
  (sort #?(:clj (.list (io/file p)) :cljs (fs/readdirSync p))))

(defn- text?
  "True when the first 512 bytes of the file hold no NUL byte."
  [p]
  #?(:clj  (with-open [in (io/input-stream p)]
             (let [buf (byte-array 512)
                   n   (max 0 (.read in buf))]
               (not-any? zero? (take n buf))))
     :cljs (let [fd  (fs/openSync p "r")
                 buf (js/Buffer.alloc 512)]
             (try
               (not (.includes (.subarray buf 0 (fs/readSync fd buf 0 512 nil)) 0))
               (finally (fs/closeSync fd))))))

;; Protocol logic, shared by both platforms.

(defn- item-type [path]
  (cond (dir? path)                                          \1
        (re-find #"(?i)\.gif$" path)                         \g
        (re-find #"(?i)\.(png|jpe?g|bmp|webp|tiff?)$" path)  \I
        (text? path)                                         \0
        :else                                                \9))

(defn- resolve-selector
  "Map a selector to a path under root, or nil when it is missing or would
  escape root (via .. or a symlink)."
  [root selector]
  (when-let [real (real-path (str root "/" (str/replace selector #"^/+" "")))]
    (when (or (= real root) (str/starts-with? real (str root "/")))
      real)))

(defn- menu [root dir {:keys [host port]}]
  (str (str/join
        (for [name  (list-dir dir)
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
    (cond (nil? path)  (error "Not found")
          (dir? path)  (menu root path opts)
          :else        {:file path})))

;; Platform networking.

#?(:clj
   (defn- read-request
     "Read the request line, capped at 1 KiB so a client cannot exhaust memory."
     [^InputStream in]
     (let [buf (ByteArrayOutputStream.)]
       (loop []
         (let [b (.read in)]
           (when-not (or (neg? b) (= b 10) (>= (.size buf) 1024))
             (.write buf b)
             (recur))))
       (str/replace (String. (.toByteArray buf) "UTF-8") #"\r$" ""))))

#?(:clj
   (defn- handle [^Socket sock root opts]
     (with-open [sock sock]
       (try
         (.setSoTimeout sock 10000)
         (let [res (respond root (read-request (.getInputStream sock)) opts)
               out (.getOutputStream sock)]
           (if (string? res)
             (.write out (.getBytes ^String res "UTF-8"))
             (io/copy (io/file (:file res)) out))
           (.flush out))
         (catch IOException _ nil)))))

#?(:cljs
   (defn- handle [sock root opts]
     (let [buf (atom "")]
       (.setEncoding sock "utf8")
       (.setTimeout sock 10000 #(.destroy sock))
       (.on sock "error" (fn [_]))
       (.on sock "data"
            (fn [chunk]
              ;; Cap the request line at 1 KiB so a client cannot exhaust memory.
              (let [s (swap! buf str chunk)
                    i (or (str/index-of s "\n") (when (>= (count s) 1024) 1024))]
                (when i
                  (.removeAllListeners sock "data")
                  (let [res (respond root (str/replace (subs s 0 i) #"\r$" "") opts)]
                    (if (string? res)
                      (.end sock res)
                      (.pipe (fs/createReadStream (:file res)) sock))))))))))

(defn start
  "Serve directory `root` over Gopher. `host` and `port` are what menus
  advertise; port 0 picks a free port. Returns the server: .close it to stop.
  On the JVM it is a ServerSocket, already listening. On Node it is a
  net.Server: wait for its \"listening\" event before reading its port."
  [root {:keys [host port] :or {host "localhost" port gopher/default-port}}]
  (let [root (or (real-path (str root)) (throw (ex-info "No such directory" {:root root})))]
    #?(:clj
       (let [server (ServerSocket. port)
             opts   {:host host :port (.getLocalPort server)}]
         (Thread/startVirtualThread
          (fn []
            (while (not (.isClosed server))
              (try
                (let [sock (.accept server)]
                  (Thread/startVirtualThread #(handle sock root opts)))
                (catch SocketException _ nil)))))
         server)
       :cljs
       (let [server (net/createServer)]
         ;; ponytail: menus and type sniffing use sync fs calls, which block the
         ;; event loop on huge directories; switch to fs.promises if that bites.
         (.on server "connection"
              #(handle % root {:host host :port (.-port (.address server))}))
         (.listen server port)
         server))))
