(ns gophure.core
  (:require [gophure.browser :as browser]
            [gophure.client :as client]
            [gophure.gopher :as gopher]
            [gophure.impl.io :as io]
            [gophure.server :as server])
  #?(:clj (:gen-class)))

(def usage
  "Usage:
  gophure serve [dir] [port] [host] [options]
                                      serve dir (default .) on port (default 70),
                                      advertising host (default localhost) in
                                      menus; logs one line per request to stderr
    --bind addr                       listen only on addr (default: every interface)
    --user name                       become this user once the port is bound
    --max-connections n               serve at most n connections at once (default 256)
    --max-typos n                     how many typos a search word may have (default 1)
    --hide-unlisted                   refuse dotfiles, gophermaps and gophertags
                                      even by direct selector
  gophure get <gopher-url>            fetch a gopher:// or gophers:// URL and print it
  gophure browse <gopher-url>         browse menus interactively")

(defn- show [{:keys [type] :as from} body]
  (case type
    (\1 \7) (doseq [{:keys [type display] :as item} (gopher/inherit-tls from (gopher/parse-menu (io/utf8 body)))]
              (println (if (#{\i \3} type)
                         (str "    " display)
                         (str "[" type "] " display "  " (gopher/url item)))))
    \0      (print (gopher/text (io/utf8 body)))
    (io/write-stdout body))
  (flush))

(def ^:private flags
  "serve's options that take a value: key, parser and check."
  {"--bind"            [:bind identity some?]
   "--user"            [:user identity some?]
   "--max-connections" [:max-connections parse-long pos-int?]
   "--max-typos"       [:max-typos parse-long nat-int?]})

(defn- serve-args
  "serve's arguments as options, with :positional for the rest, or with
  :error when an option is unknown or its value is bad."
  [args]
  (loop [[arg & more] args, opts {:positional []}]
    (cond (nil? arg)                  opts
          (= "--hide-unlisted" arg)   (recur more (assoc opts :hide? true))
          (flags arg)                 (let [[k parse ok?] (flags arg)
                                            v             (some-> (first more) parse)]
                                        (if (ok? v)
                                          (recur (rest more) (assoc opts k v))
                                          {:error (str "Bad or missing value for " arg ".")}))
          (re-find #"^--" arg)        {:error (str "Unknown option " arg ".")}
          :else                       (recur more (update opts :positional conj arg)))))

(defn- log [line]
  #?(:clj  (binding [*out* *err*] (println line))
     :cljs (.write js/process.stderr (str line "\n"))))

(defn- stop-on-signals
  "Let requests in flight finish when the process is told to stop."
  [srv]
  #?(:clj  (.addShutdownHook (Runtime/getRuntime) (Thread. #(server/stop srv)))
     :cljs (doseq [sig ["SIGINT" "SIGTERM"]]
             (js/process.once sig #(.then (server/stop srv) (fn [] (js/process.exit 0)))))))

(defn -main [& [cmd & args]]
  (case cmd
    "serve"  (let [{:keys [error hide? positional] :as opts} (serve-args args)
                   [dir port host]                           positional]
               (if error
                 (println error "\n" usage)
                 (let [srv (server/start (or dir ".")
                                         (merge (select-keys opts [:bind :user :max-connections :max-typos])
                                                {:port                       (if port (parse-long port) gopher/default-port)
                                                 :host                       (or host "localhost")
                                                 :unlisted-entries-fetchable (not hide?)
                                                 :log                        log}))]
                   (stop-on-signals srv)
                   #?(:clj @(promise)))))
    "get"    (let [url (first args)]
               (io/then (client/fetch-url url) #(show (gopher/parse-url url) %)))
    "browse" (browser/browse (first args))
    (println usage)))

#?(:cljs (set! *main-cli-fn* -main))
