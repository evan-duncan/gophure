(ns gophure.server
  "A Gopher server that serves a directory tree."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [gophure.gopher :as gopher])
  (:import (java.io ByteArrayOutputStream File InputStream IOException)
           (java.net ServerSocket Socket SocketException URLConnection)
           (java.nio.file Files InvalidPathException LinkOption Path)))

(def ^:private no-links (make-array LinkOption 0))

(defn- read-request
  "Read the request line, capped at 1 KiB so a client cannot exhaust memory."
  [^InputStream in]
  (let [buf (ByteArrayOutputStream.)]
    (loop []
      (let [b (.read in)]
        (when-not (or (neg? b) (= b 10) (>= (.size buf) 1024))
          (.write buf b)
          (recur))))
    (str/replace (String. (.toByteArray buf) "UTF-8") #"\r$" "")))

(defn- text? [^File f]
  (with-open [in (io/input-stream f)]
    (let [buf (byte-array 512)
          n   (max 0 (.read in buf))]
      (not-any? zero? (take n buf)))))

(defn- item-type [^File f]
  (let [mime (or (URLConnection/guessContentTypeFromName (.getName f)) "")]
    (cond (.isDirectory f)                  \1
          (= mime "image/gif")              \g
          (str/starts-with? mime "image/")  \I
          (text? f)                         \0
          :else                             \9)))

(defn- resolve-selector
  "Map a selector to a file under root, or nil when it is missing or would
  escape root (via .. or a symlink)."
  ^File [^Path root selector]
  (try
    (let [p (.resolve root (str/replace selector #"^/+" ""))]
      (when (Files/exists p no-links)
        (let [real (.toRealPath p no-links)]
          (when (.startsWith real root) (.toFile real)))))
    (catch InvalidPathException _ nil)))

(defn- menu [^Path root ^File dir {:keys [host port]}]
  (str (str/join
        (for [^File f (sort (.listFiles dir))
              :when (not (.isHidden f))]
          (gopher/menu-line {:type     (item-type f)
                             :display  (.getName f)
                             :selector (str "/" (.relativize root (.toPath f)))
                             :host     host
                             :port     port})))
       ".\r\n"))

(defn- error [msg]
  (str (gopher/menu-line {:type \3 :display msg :selector "" :host "error.host" :port 1})
       ".\r\n"))

(defn- handle [^Socket sock root opts]
  (with-open [sock sock]
    (try
      (.setSoTimeout sock 10000)
      ;; Anything after a tab is a search query; a directory has nothing to search.
      (let [selector (first (str/split (read-request (.getInputStream sock)) #"\t"))
            f        (resolve-selector root selector)
            out      (.getOutputStream sock)]
        (cond (nil? f)          (.write out (.getBytes (error "Not found") "UTF-8"))
              (.isDirectory f)  (.write out (.getBytes (menu root f opts) "UTF-8"))
              :else             (io/copy f out))
        (.flush out))
      (catch IOException _ nil))))

(defn start
  "Serve directory `root` over Gopher. Returns the ServerSocket: .close it to
  stop. `host` and `port` are what menus advertise; port 0 picks a free port."
  [root {:keys [host port] :or {host "localhost" port gopher/default-port}}]
  (let [root   (.toRealPath (.toPath (io/file root)) no-links)
        server (ServerSocket. port)
        opts   {:host host :port (.getLocalPort server)}]
    (Thread/startVirtualThread
     (fn []
       (while (not (.isClosed server))
         (try
           (let [sock (.accept server)]
             (Thread/startVirtualThread #(handle sock root opts)))
           (catch SocketException _ nil)))))
    server))
