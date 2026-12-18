(ns gophure.client
  "A Gopher client for the JVM. See client.cljs for Node."
  (:require [clojure.java.io :as io]
            [gophure.gopher :as gopher])
  (:import (java.io ByteArrayOutputStream)
           (java.net Socket)
           (javax.net.ssl SSLContext SSLSocket)))

(defn- connect
  "A socket to host and port. With tls, a TLS socket that checks the server's
  certificate against the system's trusted CAs and the host name."
  ^Socket [^String host port tls]
  (if tls
    (let [sock   ^SSLSocket (.createSocket (.getSocketFactory (SSLContext/getDefault)) host (int port))
          params (.getSSLParameters sock)]
      (.setEndpointIdentificationAlgorithm params "HTTPS")
      (.setSSLParameters sock params)
      sock)
    (Socket. host (int port))))

(defn fetch
  "Send `selector` to a Gopher server and return the whole response as bytes.
  With tls true, talk TLS (gophers://)."
  (^bytes [host port selector] (fetch host port selector false))
  (^bytes [host port selector tls]
   (with-open [sock (connect host port tls)
               buf  (ByteArrayOutputStream.)]
     (.setSoTimeout sock 30000)
     (doto (.getOutputStream sock)
       (.write (.getBytes (str selector "\r\n") "UTF-8"))
       (.flush))
     (io/copy (.getInputStream sock) buf)
     (.toByteArray buf))))

(defn fetch-url
  "Fetch a gopher:// or gophers:// URL. Returns the response bytes."
  ^bytes [url]
  (let [{:keys [host port selector tls]} (gopher/parse-url url)]
    (fetch host port selector tls)))
