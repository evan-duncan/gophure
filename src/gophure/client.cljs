(ns gophure.client
  "A Gopher client for Node.js. See client.clj for the JVM."
  (:require [gophure.gopher :as gopher]
            ["net" :as net]
            ["tls" :as tls]))

(defn fetch
  "Send `selector` to a Gopher server. Returns a Promise of the whole
  response as a Buffer. With tls true, talk TLS (gophers://), checking the
  server's certificate against Node's trusted CAs and the host name."
  ([host port selector] (fetch host port selector false))
  ([host port selector tls?]
   (js/Promise.
    (fn [resolve reject]
      (let [chunks #js []
            sock   (if tls?
                     (tls/connect #js {:host host :port port})
                     (net/connect #js {:host host :port port}))]
        (.setTimeout sock 30000 #(.destroy sock (js/Error. "Gopher request timed out")))
        (.on sock (if tls? "secureConnect" "connect") #(.write sock (str selector "\r\n")))
        (.on sock "data" #(.push chunks %))
        (.on sock "end" #(resolve (js/Buffer.concat chunks)))
        (.on sock "error" reject))))))

(defn fetch-url
  "Fetch a gopher:// or gophers:// URL. Returns a Promise of a Buffer."
  [url]
  (let [{:keys [host port selector tls]} (gopher/parse-url url)]
    (fetch host port selector tls)))
