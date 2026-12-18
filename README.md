# gophure

A Gopher ([RFC 1436](https://www.rfc-editor.org/rfc/rfc1436)) client and server in Clojure. No dependencies beyond Clojure; needs Java 21+.

## Usage

Serve a directory. Menus list each directory; files are sent as-is.

    $ clojure -M -m gophure.core serve ./public 7070 my.host.name

Fetch a URL. Menus print one item per line with its URL; text and binary go to stdout.

    $ clojure -M -m gophure.core get gopher://localhost:7070/1/
    $ clojure -M -m gophure.core get gopher://localhost:7070/9/logo.png > logo.png

As a library: `gophure.server/start`, `gophure.client/fetch`, and the parsers in `gophure.gopher`.

## Tests

    $ clojure -M:test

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
