(ns gophure.client
  "A Gopher client for Node.js. See client.clj for the JVM."
  (:require [gophure.gopher :as gopher]
            ["net" :as net]))

(defn fetch
  "Send `selector` to a Gopher server. Returns a Promise of the whole
  response as a Buffer."
  [host port selector]
  (js/Promise.
   (fn [resolve reject]
     (let [chunks #js []
           sock   (net/connect #js {:host host :port port})]
       (.setTimeout sock 30000 #(.destroy sock (js/Error. "Gopher request timed out")))
       (.on sock "connect" #(.write sock (str selector "\r\n")))
       (.on sock "data" #(.push chunks %))
       (.on sock "end" #(resolve (js/Buffer.concat chunks)))
       (.on sock "error" reject)))))

(defn fetch-url
  "Fetch a gopher:// URL. Returns a Promise of a Buffer."
  [url]
  (let [{:keys [host port selector]} (gopher/parse-url url)]
    (fetch host port selector)))
