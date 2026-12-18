(ns gophure.core
  (:require [gophure.browser :as browser]
            [gophure.client :as client]
            [gophure.gopher :as gopher]
            [gophure.impl.io :as io]
            [gophure.server :as server])
  #?(:clj (:gen-class)))

(def usage
  "Usage:
  gophure serve [dir] [port] [host]   serve dir (default .) on port (default 70)
  gophure get <gopher-url>            fetch a URL and print it
  gophure browse <gopher-url>         browse menus interactively")

(defn- show [type body]
  (case type
    (\1 \7) (doseq [{:keys [type display] :as item} (gopher/parse-menu (io/utf8 body))]
              (println (if (#{\i \3} type)
                         (str "    " display)
                         (str "[" type "] " display "  " (gopher/url item)))))
    \0      (print (gopher/text (io/utf8 body)))
    (io/write-stdout body))
  (flush))

(defn -main [& [cmd & args]]
  (case cmd
    "serve"  (let [[dir port host] args]
               (server/start (or dir ".")
                             {:port (if port (parse-long port) gopher/default-port)
                              :host (or host "localhost")})
               #?(:clj @(promise)))
    "get"    (let [url (first args)]
               (io/then (client/fetch-url url) #(show (:type (gopher/parse-url url)) %)))
    "browse" (browser/browse (first args))
    (println usage)))

#?(:cljs (set! *main-cli-fn* -main))
