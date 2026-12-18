(ns gophure.core
  (:require [clojure.string :as str]
            [gophure.client :as client]
            [gophure.gopher :as gopher]
            [gophure.server :as server])
  (:gen-class))

(def usage
  "Usage:
  gophure serve [dir] [port] [host]   serve dir (default .) on port (default 70)
  gophure get <gopher-url>            fetch a URL and print it")

(defn- show [url]
  (let [{:keys [type]} (gopher/parse-url url)
        body           (client/fetch-url url)]
    (case type
      (\1 \7) (doseq [{:keys [type display] :as item}
                      (gopher/parse-menu (String. body "UTF-8"))]
                (println (if (#{\i \3} type)
                           (str "    " display)
                           (format "[%s] %s  %s" type display (gopher/url item)))))
      \0      (print (str/replace (String. body "UTF-8") #"\r?\n\.\r?\n$" "\n"))
      (.write System/out body))
    (flush)))

(defn -main [& [cmd & args]]
  (case cmd
    "serve" (let [[dir port host] args]
              (server/start (or dir ".")
                            {:port (if port (parse-long port) gopher/default-port)
                             :host (or host "localhost")})
              @(promise))
    "get"   (show (first args))
    (println usage)))
