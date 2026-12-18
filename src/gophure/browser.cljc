(ns gophure.browser
  "Interactive Gopher menu browsing. The state is
  {:history [{:item item :items [item ...]} ...] :bookmarks path}: each menu
  on the history is the item that opened it, with its search words as
  :query, and the menu's parsed items. The last one is on screen. :bookmarks
  is the file bookmarks are kept in."
  (:require [clojure.string :as str]
            [gophure.client :as client]
            [gophure.gopher :as gopher]
            [gophure.impl.io :as io]))

(def help
  "Commands:
  <n>            open item n
  <n> <words>    search with item n
  s <n> [name]   save item n to a file (default: its own name)
  s! <n> [name]  save item n, replacing a file that is there
  b              go back
  r              reload this menu
  u              show this menu's URL
  a              bookmark this menu
  m              show bookmarks
  <gopher-url>   open a gopher:// or gophers:// URL
  (empty)        show the menu again
  ?              this help
  q              quit
Text shows on screen, through $PAGER on a terminal. Other files are saved to
the current directory.")

(defn- link? [{:keys [type]}]
  (not (#{\i \3} type)))

(defn render
  "Render a menu with its links numbered from 1."
  [items]
  (let [n (volatile! 0)]
    (str/join "\n"
              (for [{:keys [type display] :as item} items]
                (if (link? item)
                  (let [s (str (vswap! n inc))]
                    (str (subs "   " (min 3 (count s))) s " [" type "] " display))
                  (str "        " display))))))

(defn- file-name [selector]
  (let [name (last (str/split selector #"/"))]
    (if (or (str/blank? name) (#{"." ".."} name)) "download" name)))

(defn- with-mirrors
  "A \"+\" item is another server for the item before it, so it opens as
  that item's type."
  [items]
  (first (reduce (fn [[out prev] {:keys [type] :as item}]
                   (if (= \+ type)
                     [(conj out (cond-> item prev (assoc :mirror-of prev))) prev]
                     [(conj out item) type]))
                 [[] nil]
                 items)))

(defn- url-of
  "The URL of an item, with its search words, if any, after %09."
  [{:keys [query] :as item}]
  (gopher/url (cond-> item query (update :selector str \tab query))))

(defn- fetch [{:keys [host port selector tls]} query]
  (client/fetch host port (cond-> selector query (str \tab query)) tls))

(defn- save
  "Fetch item and save it to name. Reports the outcome."
  [state item name overwrite]
  (io/then (fetch item nil)
           (fn [body]
             (io/save! name body overwrite)
             (println "Saved" name)
             state)))

(defn- open-menu
  "Fetch the menu at item and show it. With replace, it takes the place of
  the menu on screen instead of going on top."
  [state item query replace]
  (io/then (fetch item query)
           (fn [body]
             (let [items (with-mirrors (gopher/inherit-tls item (gopher/parse-menu (io/utf8 body))))]
               (println (render items))
               (update state :history #(conj (cond-> % replace pop)
                                             {:item (cond-> item query (assoc :query query)) :items items}))))))

(defn- open
  "Open an item. Menus are shown and pushed onto the history; text is shown;
  other files are saved; for sessions on other protocols, says how to start
  one."
  [state {:keys [type host port selector mirror-of] :as item} query]
  (let [type  (or mirror-of type)
        query (or query (:query item))
        item  (dissoc item :query)]
    (cond
      (and (= type \7) (nil? query))
      (do (println "Searching needs words: <n> <words>") state)

      (#{\1 \7} type)
      (open-menu state item query false)

      (and (= type \h) (str/starts-with? selector "URL:"))
      (do (println (subs selector 4)) state)

      (#{\0 \h} type)
      (io/then (fetch item nil) (fn [body] (io/page! (gopher/text (io/utf8 body))) state))

      (#{\4 \5 \6 \9 \g \I \d \s \;} type)
      (save state item (file-name selector) false)

      (#{\8 \T} type)
      (do (println (str "A " (if (= \8 type) "telnet" "tn3270") " session. Start it with: "
                        (if (= \8 type) "telnet" "tn3270") " " host " " port
                        (when-not (str/blank? selector) (str "\nLog in as: " selector))))
          state)

      (= \2 type)
      (do (println (str "A CSO phone book at " host " port " port ". Query it with a ph client."))
          state)

      :else
      (do (println "Unsupported item type:" type) state))))

(defn- item-at
  "The item a URL names, with search words after %09 as :query."
  [url]
  (let [{:keys [selector] :as item} (gopher/parse-url url)
        [selector query]            (str/split selector #"\t" 2)]
    (cond-> (assoc item :selector selector) query (assoc :query query))))

(defn- bookmarks
  "The bookmarks file's lines as [url title] pairs."
  [path]
  (for [line  (some-> (io/read-file path) str/split-lines)
        :when (not (str/blank? line))]
    (str/split line #"\t" 2)))

(defn- bookmark
  "Add the menu on screen to the bookmarks file, unless it is there. A line
  is the menu's URL, a tab and its title."
  [{:keys [history] :as state}]
  (if-let [item (:item (peek history))]
    (let [url (url-of item)]
      (if (some #(= url (first %)) (bookmarks (:bookmarks state)))
        (println "Already bookmarked.")
        (do (io/append! (:bookmarks state) (str url \tab (or (:display item) url) "\n"))
            (println "Bookmarked" url)))
      state)
    (do (println "No menu to bookmark.") state)))

(defn- show-bookmarks
  "Show the bookmarks as a menu on top of the history."
  [state]
  (if-let [items (seq (for [[url title] (bookmarks (:bookmarks state))]
                        (assoc (item-at url) :display (or title url))))]
    (do (println (render items))
        (update state :history conj {:item nil :items (vec items)}))
    (do (println "No bookmarks yet. Type a to bookmark the menu on screen.") state)))

(defn step
  "Act on one line of input. Returns the next state, or nil to quit. On Node
  the state may come in a Promise."
  [state line]
  (let [line                (str/trim line)
        {:keys [item items]} (peek (:history state))
        [_ n query]         (re-matches #"(\d+)(?:\s+(.+))?" line)
        [_ save! sn name]   (re-matches #"s(!?)\s+(\d+)(?:\s+(.+))?" line)
        link                (fn [n] (get (filterv link? items) (dec (parse-long n))))]
    (cond
      (= "q" line)  nil
      (= "" line)   (do (some-> items render println) state)
      (= "?" line)  (do (println help) state)
      (= "b" line)  (if (next (:history state))
                      (let [state (update state :history pop)]
                        (println (render (:items (peek (:history state)))))
                        state)
                      (do (println "Nothing to go back to.") state))
      (= "r" line)  (if item
                      (open-menu state (dissoc item :query) (:query item) true)
                      (do (println "Nothing to reload.") state))
      (= "u" line)  (do (println (if item (url-of item) "No URL: this is the bookmarks menu, or nothing is open."))
                        state)
      (= "a" line)  (bookmark state)
      (= "m" line)  (show-bookmarks state)
      (re-find #"(?i)^gophers?://" line)
      (open state (item-at line) nil)
      sn            (if-let [target (link sn)]
                      (save state target (or name (file-name (:selector target))) (= "!" save!))
                      (do (println "No item" sn) state))
      n             (if-let [target (link n)]
                      (open state target query)
                      (do (println "No item" n) state))
      :else         (do (println "Unknown command. Type ? for help.") state))))

(defn browse
  "Browse interactively, starting at url. Bookmarks are kept in
  ~/.gophure-bookmarks."
  [url]
  (println "Type ? for help.")
  (io/prompt-loop "gophure> " step {:history [] :bookmarks (io/home-file ".gophure-bookmarks")} url))
