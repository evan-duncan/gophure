(ns gophure.impl.server
  "Node.js file system and socket access for gophure.server."
  (:require [clojure.string :as str]
            ["child_process" :as child-process]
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

(defn now []
  (.toISOString (js/Date.)))

(defn- handle [sock respond port]
  (let [buf      (atom "")
        remote   (.-remoteAddress sock)
        ;; The whole request line must arrive within 10 seconds, so a client
        ;; cannot hold a connection by sending a byte at a time.
        deadline (js/setTimeout #(do (respond :timeout port remote) (.destroy sock)) 10000)
        answer   (fn [request]
                   (js/clearTimeout deadline)
                   (.removeAllListeners sock "data")
                   (let [res (respond request port remote)]
                     (cond (nil? res)  (.destroy sock)
                           (:file res) (-> (fs/createReadStream (:file res))
                                           (.on "error" #(.destroy sock))
                                           (.pipe sock))
                           :else       (.end sock (:body res)))))]
    (.setEncoding sock "utf8")
    ;; Idle timeout, which also ends a reply the client has stopped reading.
    (.setTimeout sock 10000 #(.destroy sock))
    (.on sock "close" #(js/clearTimeout deadline))
    (.on sock "error" (fn [_]))
    (.on sock "data"
         (fn [chunk]
           ;; Cap the request line at 1 KiB so a client cannot exhaust memory.
           ;; A longer line is refused (the connection closes), not cut short.
           (let [s (swap! buf str chunk)
                 i (str/index-of s "\n")]
             (cond (and i (<= i 1024)) (answer (str/replace (subs s 0 i) #"\r$" ""))
                   (> (count s) 1024)  (answer :too-long)))))))

(defn- id [flag user]
  (try (js/parseInt (child-process/execFileSync "id" #js [flag user] #js {:encoding "utf8"}))
       (catch :default _ (throw (ex-info (str "No such user: " user) {:user user})))))

(defn- drop-privileges!
  "Become user, with their group and no supplementary groups."
  [user]
  (let [uid (id "-u" user)
        gid (id "-g" user)]
    (try (js/process.setgroups #js [])
         (js/process.setgid gid)
         (js/process.setuid uid)
         (catch :default e
           (throw (js/Error. (str (ex-message e) ": dropping privileges needs the server started as root")))))))

(defn listen
  "Listen on port (0 picks a free one) at bind (nil for every interface) and
  answer each connection with (respond request bound-port remote-address).
  request is the request line, or :too-long, :timeout or :busy (over
  max-connections at once, closed unanswered). respond returns {:body string},
  {:file path} or nil to close without a reply. With user, become that user
  once the port is bound. Returns the net.Server; it emits \"listening\" once
  the port is bound and privileges are dropped."
  [{:keys [port bind max-connections user]} respond]
  (let [server (net/createServer)
        bound  #(.-port (.address server))]
    (set! (.-maxConnections server) max-connections)
    (.on server "drop" #(respond :busy (bound) (some-> % .-remoteAddress)))
    (.on server "connection" #(handle % respond (bound)))
    (when user
      ;; Registered first, so it runs before anyone else hears "listening".
      (.prependOnceListener server "listening"
                            #(try (drop-privileges! user)
                                  (catch :default e
                                    (.close server)
                                    (throw e)))))
    (if bind (.listen server port bind) (.listen server port))
    server))

(defn stop
  "Stop accepting and wait up to grace-ms for requests in flight. Returns a
  Promise."
  [server grace-ms]
  (js/Promise.
   (fn [resolve]
     (let [t (js/setTimeout resolve grace-ms)]
       (.close server (fn [_] (js/clearTimeout t) (resolve)))))))
