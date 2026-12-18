# gophure

A Gopher ([RFC 1436](https://www.rfc-editor.org/rfc/rfc1436)) client and server in Clojure, for the JVM (Java 21+) and Node.js. No dependencies beyond Clojure and ClojureScript.

## Usage

Serve a directory. Menus list each directory, ending with a search item for it; files are sent as-is. Items are typed by extension where it names a kind (images, `.html`, sound, video, documents such as `.pdf`, `.hqx`, `.uue`), else as text or binary by content; names holding a tab or line break are left out. Unless the directory has its own, `caps.txt` describes the server to clients that ask. Gopher+ requests are answered as plain Gopher. Dotfiles, `gophermap` and `gophertag` files are never listed, but clients can still fetch them by selector unless you pass `--hide-unlisted`. A search (type 7) sent to a directory lists the files beneath it that hold every search word in their name or, for text files, their contents, best match first. Matching is fuzzy: case is ignored, a word may match the start of a longer one, and words of four letters or more may be one typo off (`--max-typos n` changes that). A `URL:` selector, as sent by clients that cannot open `h` links to the web themselves, gets an HTML page that redirects to the URL; only http, https, ftp, gopher, gophers, gemini and mailto URLs are redirected. Request lines over 1 KiB are refused.

    $ clojure -M -m gophure.core serve ./public 7070 my.host.name

The server logs one line per request to stderr: time, client address, outcome (`menu`, `file`, `search`, `redirect`, `not-found`, `error`, or `busy`, `timeout`, `too-long` for refused connections) and selector. Search words are never logged. Options:

- `--bind addr` listens on one address instead of every interface.
- `--user name` binds the port, then becomes that user (with their group and no supplementary groups), so you can start as root to serve port 70. On the JVM add `-J--enable-native-access=ALL-UNNAMED` to silence Java's native-access warning.
- `--max-connections n` serves at most n connections at once (default 256); more are closed.
- `--hide-unlisted` and `--max-typos n`, above.

On SIGINT or SIGTERM the server stops accepting and gives requests in flight up to 10 seconds to finish.

    # clojure -J--enable-native-access=ALL-UNNAMED -M -m gophure.core serve /srv/gopher 70 my.host.name --user gopher

A directory with a `gophermap` file serves that file as its menu instead of a listing. Each line with a tab is an item, `Tdisplay<TAB>selector<TAB>host<TAB>port`, where `T` is the item type. Missing fields default to this server, and a selector without a leading `/` is relative to the directory. Lines without a tab are info text. An item with `*` or `?` wildcards in its display and nothing after the tab is a glob: it lists every matching entry, sorted by name. A glob of type `?` types each match by its file. A directory matched by a glob shows the text of its `gophertag` file, if it has one, instead of its name.

    Welcome to my hole.
    0About me	about.txt
    1Phlog	/phlog
    1Floodgap	/	gopher.floodgap.com	70
    hMy website	URL:https://example.org
    0*.txt	
    ?*	

Fetch a URL. `gophers://` URLs talk TLS, checking the server's certificate, and IPv6 hosts go in brackets (`gopher://[::1]/`). Menus print one item per line with its URL; text and binary go to stdout.

    $ clojure -M -m gophure.core get gopher://localhost:7070/1/
    $ clojure -M -m gophure.core get gopher://localhost:7070/9/logo.png > logo.png

Browse interactively. Menu links are numbered: type a number to open one, `b` to go back, `?` for help, `q` to quit. Text shows through `$PAGER` (default `less -FX`) on a terminal; other files are saved to the current directory. `s <n> [name]` saves any item under a name of your choosing, and `s! <n> [name]` replaces a file already there. `r` reloads the menu, `u` shows its URL, `a` bookmarks it and `m` lists bookmarks (kept in `~/.gophure-bookmarks`). Telnet, tn3270 and CSO items say which command to run; `+` items open as the item they mirror. Items on the same server as a `gophers://` menu are fetched over TLS too.

    $ clojure -M -m gophure.core browse gopher://localhost:7070/

### Node.js

Build `target/gophure.js` once, then use it the same way:

    $ clojure -M:node
    $ node target/gophure.js serve ./public 7070
    $ node target/gophure.js get gopher://localhost:7070/1/
    $ node target/gophure.js browse gopher://localhost:7070/

### As a library

`gophure.server/start` and `stop`, `gophure.client/fetch`, and the parsers in `gophure.gopher`. On Node, `fetch` returns a Promise of a Buffer, and `start` returns a `net.Server` that emits `"listening"` once its port is bound.

## Tests

    $ clojure -M:test                               # JVM
    $ clojure -M:test-node && node target/test.js   # Node.js

## License

    A Gopher server
    Copyright (C) 2022  Evan Duncan

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>.
