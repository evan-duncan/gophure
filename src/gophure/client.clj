(ns gophure.client
  "A Gopher client for the JVM. See client.cljs for Node."
  (:require [clojure.java.io :as io]
            [gophure.gopher :as gopher])
  (:import (java.io ByteArrayOutputStream)
           (java.net Socket)))

(defn fetch
  "Send `selector` to a Gopher server and return the whole response as bytes."
  ^bytes [host port selector]
  (with-open [sock (Socket. ^String host (int port))
              buf  (ByteArrayOutputStream.)]
    (.setSoTimeout sock 30000)
    (doto (.getOutputStream sock)
      (.write (.getBytes (str selector "\r\n") "UTF-8"))
      (.flush))
    (io/copy (.getInputStream sock) buf)
    (.toByteArray buf)))

(defn fetch-url
  "Fetch a gopher:// URL. Returns the response bytes."
  ^bytes [url]
  (let [{:keys [host port selector]} (gopher/parse-url url)]
    (fetch host port selector)))
