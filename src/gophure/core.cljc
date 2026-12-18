(ns gophure.core
  (:require [clojure.string :as str]
            [gophure.client :as client]
            [gophure.gopher :as gopher]
            [gophure.server :as server])
  #?(:clj (:gen-class)))

(def usage
  "Usage:
  gophure serve [dir] [port] [host]   serve dir (default .) on port (default 70)
  gophure get <gopher-url>            fetch a URL and print it")

(defn- utf8 [body]
  #?(:clj (String. ^bytes body "UTF-8") :cljs (.toString body "utf8")))

(defn- show [type body]
  (case type
    (\1 \7) (doseq [{:keys [type display] :as item} (gopher/parse-menu (utf8 body))]
              (println (if (#{\i \3} type)
                         (str "    " display)
                         (str "[" type "] " display "  " (gopher/url item)))))
    \0      (print (str/replace (utf8 body) #"\r?\n\.\r?\n$" "\n"))
    #?(:clj (.write System/out ^bytes body) :cljs (.write js/process.stdout body)))
  (flush))

(defn -main [& [cmd & args]]
  (case cmd
    "serve" (let [[dir port host] args]
              (server/start (or dir ".")
                            {:port (if port (parse-long port) gopher/default-port)
                             :host (or host "localhost")})
              #?(:clj @(promise)))
    "get"   (let [url  (first args)
                  type (:type (gopher/parse-url url))]
              #?(:clj  (show type (client/fetch-url url))
                 :cljs (.then (client/fetch-url url) #(show type %))))
    (println usage)))

#?(:cljs (set! *main-cli-fn* -main))
