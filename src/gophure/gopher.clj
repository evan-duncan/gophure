(ns gophure.gopher
  "Gopher protocol (RFC 1436) pieces shared by the client and the server."
  (:require [clojure.string :as str])
  (:import (java.net URI)))

(def default-port 70)

(defn menu-line
  "Render one menu item as a Gopher menu line."
  [{:keys [type display selector host port]}]
  (str type display \tab selector \tab host \tab port "\r\n"))

(defn parse-menu
  "Parse a Gopher menu response into a seq of item maps, stopping at the
  terminating \".\" line."
  [text]
  (for [line  (str/split-lines text)
        :while (not= "." line)
        :when (seq line)
        :let  [[display selector host port] (str/split (subs line 1) #"\t")]]
    {:type     (first line)
     :display  display
     :selector selector
     :host     host
     :port     (some-> port parse-long)}))

(defn parse-url
  "Parse a gopher:// URL (RFC 4266) into {:host :port :type :selector}.
  A missing type means a menu (1); a search query is the selector's %09 part."
  [url]
  (let [uri  (URI. url)
        path (str/replace (or (.getPath uri) "") #"^/" "")]
    {:host     (.getHost uri)
     :port     (if (pos? (.getPort uri)) (.getPort uri) default-port)
     :type     (if (seq path) (first path) \1)
     :selector (if (seq path) (subs path 1) "")}))

(defn url
  "Render a menu item as a gopher:// URL."
  [{:keys [host port type selector]}]
  (.toASCIIString
   (URI. "gopher" nil host (if (= port default-port) -1 port) (str "/" type selector) nil nil)))
