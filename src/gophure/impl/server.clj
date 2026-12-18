(ns gophure.impl.server
  "JVM file system and socket access for gophure.server."
  (:require [clojure.java.io :as io]
            [clojure.string :as str])
  (:import (java.io ByteArrayOutputStream IOException InputStream)
           (java.lang.foreign FunctionDescriptor Linker Linker$Option MemoryLayout MemorySegment ValueLayout)
           (java.net InetAddress ServerSocket Socket SocketException SocketTimeoutException)
           (java.nio.file LinkOption Paths)
           (java.util Collections WeakHashMap)
           (java.util.concurrent Semaphore TimeUnit)))

(def ^:private no-links (make-array LinkOption 0))

(defn real-path
  "The canonical path of p, or nil when it does not exist or is invalid."
  [p]
  (try (str (.toRealPath (Paths/get p (make-array String 0)) no-links))
       (catch Exception _ nil)))

(defn dir? [p]
  (.isDirectory (io/file p)))

(defn read-text [p]
  (slurp p))

(defn list-dir [p]
  (sort (.list (io/file p))))

(defn text?
  "True when the first 512 bytes of the file hold no NUL byte."
  [p]
  (with-open [in (io/input-stream p)]
    (let [buf (byte-array 512)
          n   (max 0 (.read in buf))]
      (not-any? zero? (take n buf)))))

(defn now []
  (str (java.time.Instant/now)))

(defn- read-request
  "Read the request line. Returns :too-long when it runs past 1 KiB, and
  :timeout when it takes over 10 seconds in all. The caps keep a client from
  exhausting memory or holding a connection by sending a byte at a time; a
  longer line is refused, not cut short."
  [^Socket sock]
  (let [in       (.getInputStream sock)
        buf      (ByteArrayOutputStream.)
        deadline (+ (System/currentTimeMillis) 10000)]
    (try
      (loop []
        (let [left (- deadline (System/currentTimeMillis))]
          (if (<= left 0)
            :timeout
            (let [b (do (.setSoTimeout sock (int left)) (.read in))]
              (cond (or (neg? b) (= b 10)) (str/replace (String. (.toByteArray buf) "UTF-8") #"\r$" "")
                    (>= (.size buf) 1024)  :too-long
                    :else                  (do (.write buf b) (recur)))))))
      (catch SocketTimeoutException _ :timeout))))

(defn- remote [^Socket sock]
  (.getHostAddress (.getInetAddress sock)))

(defn- handle [^Socket sock respond port ^Semaphore permits]
  (try
    (with-open [sock sock]
      (when-let [res (respond (read-request sock) port (remote sock))]
        (let [out (.getOutputStream sock)]
          ;; ponytail: no write timeout on the JVM, so a client that stops
          ;; reading holds its connection slot; add a watchdog if that bites.
          (if-let [file (:file res)]
            (io/copy (io/file file) out)
            (.write out (.getBytes ^String (:body res) "UTF-8")))
          (.flush out))))
    (catch IOException _ nil)
    (finally (.release permits))))

;; Each server's connection permits, so stop can wait for them.
(def ^:private servers (Collections/synchronizedMap (WeakHashMap.)))

(defn- native [name & args]
  (let [linker (Linker/nativeLinker)
        f      (.downcallHandle linker
                                (.get (.find (.defaultLookup linker) name))
                                (FunctionDescriptor/of ValueLayout/JAVA_INT
                                                       (into-array MemoryLayout (map #(if (instance? MemorySegment %)
                                                                                         ValueLayout/ADDRESS
                                                                                         ValueLayout/JAVA_INT)
                                                                                      args)))
                                (make-array Linker$Option 0))]
    (when-not (zero? (.invokeWithArguments f (vec args)))
      (throw (ex-info (str name " failed: dropping privileges needs the server started as root") {})))))

(defn- id [flag user]
  (let [p   (.start (ProcessBuilder. ["id" flag user]))
        out (str/trim (slurp (.getInputStream p)))]
    (or (when (zero? (.waitFor p)) (parse-long out))
        (throw (ex-info (str "No such user: " user) {:user user})))))

(defn- drop-privileges!
  "Become user, with their group and no supplementary groups."
  [user]
  (let [uid (id "-u" user)
        gid (id "-g" user)]
    (native "setgroups" (int 0) MemorySegment/NULL)
    (native "setgid" (int gid))
    (native "setuid" (int uid))))

(defn listen
  "Listen on port (0 picks a free one) at bind (nil for every interface) and
  answer each connection with (respond request bound-port remote-address).
  request is the request line, or :too-long, :timeout or :busy (over
  max-connections at once, closed unanswered). respond returns {:body string},
  {:file path} or nil to close without a reply. With user, become that user
  once the port is bound. Returns the ServerSocket, already listening."
  [{:keys [port bind max-connections user]} respond]
  (let [server  (ServerSocket. port 50 (some-> bind InetAddress/getByName))
        bound   (.getLocalPort server)
        permits (Semaphore. max-connections)]
    (when user
      (try (drop-privileges! user)
           (catch Throwable e (.close server) (throw e))))
    (.put servers server [permits max-connections])
    (Thread/startVirtualThread
     (fn []
       (while (not (.isClosed server))
         (try
           (let [sock (.accept server)]
             (if (.tryAcquire permits)
               (Thread/startVirtualThread #(handle sock respond bound permits))
               (with-open [sock sock] (respond :busy bound (remote sock)))))
           (catch SocketException _ nil)))))
    server))

(defn stop
  "Stop accepting and wait up to grace-ms for requests in flight."
  [^ServerSocket server grace-ms]
  (.close server)
  (when-let [[^Semaphore permits n] (.get servers server)]
    (when (.tryAcquire permits n grace-ms TimeUnit/MILLISECONDS)
      (.release permits n))))
