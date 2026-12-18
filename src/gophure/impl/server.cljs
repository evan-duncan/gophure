(ns gophure.impl.server
  "Node.js file system and socket access for gophure.server."
  (:require [clojure.string :as str]
            ["fs" :as fs]
            ["net" :as net]))

;; ponytail: menus and type sniffing use sync fs calls, which block the event
;; loop on huge directories; switch to fs.promises if that bites.

(defn real-path
  "The canonical path of p, or nil when it does not exist or is invalid."
  [p]
  (try (fs/realpathSync p) (catch :default _ nil)))

(defn dir? [p]
  (.isDirectory (fs/statSync p)))

(defn read-text [p]
  (fs/readFileSync p "utf8"))

(defn list-dir [p]
  (sort (fs/readdirSync p)))

(defn text?
  "True when the first 512 bytes of the file hold no NUL byte."
  [p]
  (let [fd  (fs/openSync p "r")
        buf (js/Buffer.alloc 512)]
    (try
      (not (.includes (.subarray buf 0 (fs/readSync fd buf 0 512 nil)) 0))
      (finally (fs/closeSync fd)))))

(defn- handle [sock respond port]
  (let [buf (atom "")]
    (.setEncoding sock "utf8")
    (.setTimeout sock 10000 #(.destroy sock))
    (.on sock "error" (fn [_]))
    (.on sock "data"
         (fn [chunk]
           ;; Cap the request line at 1 KiB so a client cannot exhaust memory.
           ;; A longer line is refused (the connection closes), not cut short.
           (let [s (swap! buf str chunk)
                 i (str/index-of s "\n")]
             (cond
               (and i (<= i 1024))
               (do (.removeAllListeners sock "data")
                   (let [res (respond (str/replace (subs s 0 i) #"\r$" "") port)]
                     (if (string? res)
                       (.end sock res)
                       (.pipe (fs/createReadStream (:file res)) sock))))

               (> (count s) 1024)
               (.destroy sock)))))))

(defn listen
  "Listen on port (0 picks a free one) and answer each request line with
  (respond line bound-port), a string or {:file path}. Returns the net.Server;
  it emits \"listening\" once the port is bound."
  [port respond]
  (let [server (net/createServer)]
    (.on server "connection" #(handle % respond (.-port (.address server))))
    (.listen server port)
    server))
