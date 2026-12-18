(ns gophure.client
  "A Gopher client. On the JVM `fetch` returns the response bytes; on Node it
  returns a Promise of a Buffer."
  (:require [gophure.gopher :as gopher]
            #?@(:clj  [[clojure.java.io :as io]]
                :cljs [["net" :as net]]))
  #?(:clj (:import (java.io ByteArrayOutputStream)
                   (java.net Socket))))

(defn fetch
  "Send `selector` to a Gopher server and return the whole response."
  [host port selector]
  #?(:clj
     (with-open [sock (Socket. ^String host (int port))
                 buf  (ByteArrayOutputStream.)]
       (.setSoTimeout sock 30000)
       (doto (.getOutputStream sock)
         (.write (.getBytes (str selector "\r\n") "UTF-8"))
         (.flush))
       (io/copy (.getInputStream sock) buf)
       (.toByteArray buf))
     :cljs
     (js/Promise.
      (fn [resolve reject]
        (let [chunks #js []
              sock   (net/connect #js {:host host :port port})]
          (.setTimeout sock 30000 #(.destroy sock (js/Error. "Gopher request timed out")))
          (.on sock "connect" #(.write sock (str selector "\r\n")))
          (.on sock "data" #(.push chunks %))
          (.on sock "end" #(resolve (js/Buffer.concat chunks)))
          (.on sock "error" reject))))))

(defn fetch-url
  "Fetch a gopher:// URL."
  [url]
  (let [{:keys [host port selector]} (gopher/parse-url url)]
    (fetch host port selector)))
