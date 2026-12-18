(ns gophure.impl.server
  "JVM file system and socket access for gophure.server."
  (:require [clojure.java.io :as io]
            [clojure.string :as str])
  (:import (java.io ByteArrayOutputStream IOException InputStream)
           (java.net ServerSocket Socket SocketException)
           (java.nio.file LinkOption Paths)))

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

(defn- read-request
  "Read the request line, or nil when it runs past 1 KiB. The cap keeps a
  client from exhausting memory; a longer line is refused, not cut short."
  [^InputStream in]
  (let [buf (ByteArrayOutputStream.)]
    (loop []
      (let [b (.read in)]
        (cond (or (neg? b) (= b 10)) (str/replace (String. (.toByteArray buf) "UTF-8") #"\r$" "")
              (>= (.size buf) 1024)  nil
              :else                  (do (.write buf b) (recur)))))))

(defn- handle [^Socket sock respond port]
  (with-open [sock sock]
    (try
      (.setSoTimeout sock 10000)
      (when-let [request (read-request (.getInputStream sock))]
        (let [res (respond request port)
              out (.getOutputStream sock)]
          (if (string? res)
            (.write out (.getBytes ^String res "UTF-8"))
            (io/copy (io/file (:file res)) out))
          (.flush out)))
      (catch IOException _ nil))))

(defn listen
  "Listen on port (0 picks a free one) and answer each request line with
  (respond line bound-port), a string or {:file path}. Returns the
  ServerSocket, already listening."
  [port respond]
  (let [server (ServerSocket. port)
        bound  (.getLocalPort server)]
    (Thread/startVirtualThread
     (fn []
       (while (not (.isClosed server))
         (try
           (let [sock (.accept server)]
             (Thread/startVirtualThread #(handle sock respond bound)))
           (catch SocketException _ nil)))))
    server))
