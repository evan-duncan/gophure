(ns gophure.core
  (:require [gophure.browser :as browser]
            [gophure.client :as client]
            [gophure.gopher :as gopher]
            [gophure.impl.io :as io]
            [gophure.server :as server])
  #?(:clj (:gen-class)))

(def usage
  "Usage:
  gophure serve [dir] [port] [host] [--hide-unlisted] [--max-typos n]
                                      serve dir (default .) on port (default 70);
                                      --hide-unlisted refuses dotfiles, gophermaps
                                      and gophertags even by direct selector;
                                      --max-typos sets how many typos a search
                                      word may have (default 1)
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

(defn- serve-args
  "Split serve's arguments into {:hide? :max-typos :positional}."
  [args]
  (loop [[arg & more] args, opts {:positional []}]
    (case arg
      nil               opts
      "--hide-unlisted" (recur more (assoc opts :hide? true))
      "--max-typos"     (recur (rest more) (assoc opts :max-typos (parse-long (str (first more)))))
      (recur more (update opts :positional conj arg)))))

(defn -main [& [cmd & args]]
  (case cmd
    "serve"  (let [{:keys [hide? max-typos positional] :as opts} (serve-args args)
                   [dir port host]                                positional]
               (if (and (contains? opts :max-typos) (not (nat-int? max-typos)))
                 (println "--max-typos needs a whole number.\n" usage)
                 (do (server/start (or dir ".")
                                   (cond-> {:port                       (if port (parse-long port) gopher/default-port)
                                            :host                       (or host "localhost")
                                            :unlisted-entries-fetchable (not hide?)}
                                     max-typos (assoc :max-typos max-typos)))
                     #?(:clj @(promise)))))
    "get"    (let [url (first args)]
               (io/then (client/fetch-url url) #(show (:type (gopher/parse-url url)) %)))
    "browse" (browser/browse (first args))
    (println usage)))

#?(:cljs (set! *main-cli-fn* -main))
