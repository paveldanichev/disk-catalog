# Disk Catalog

A Swing desktop app (Java 21) that creates CSV catalogs of folder trees, browses a catalog like
Windows Explorer, and compares two catalogs.

## Build

```bash
mvn clean package
```

This produces the executable uber jar `target/disk-catalog-1.0.jar`.

## Run

GUI:

```bash
java -jar target/disk-catalog-1.0.jar
```

Command line (with arguments, the jar runs the `FolderToCsv` tool instead of the GUI):

```bash
java -jar target/disk-catalog-1.0.jar [-c|--continue] [-r|--retry] [--nohash] <rootFolder> <outputCsv>
```

## Features

- **Create Catalog** (Ctrl+N): lists every file below a folder into a CSV with
  `path,name,extension,size,modified,sha256`. Modes: full (with SHA-256), without hashes
  (`--nohash`), continue/update an existing CSV reusing unchanged hashes (`--continue`), and
  retry only the rows with missing data (`--retry`). The CSV is proposed in the Documents folder (or
  the working folder if there is none) as `<folder>_catalog.csv`, e.g. `Photos_catalog.csv`, or
  `C_catalog.csv` for the whole drive `C:\`. A progress dialog shows bytes and files done,
  the current file, the time left and the tool's output, and can cancel the run. A cancelled run
  stops like an interrupted one: run Continue later to complete it.
- **Open Catalog** (Ctrl+O): folder tree on the left, Explorer-style details (name, size, date
  modified, type, number of files, SHA-256) on the right. A folder's size, file count and date
  modified (the newest of the files below it) cover everything below it. Back/Forward/Up, an editable address bar,
  sortable columns (folders stay on top), and a context menu to copy names, paths and hashes.
  The **% of folder** column draws each row's share of the folder as a bar (blue, orange from a
  quarter, red from a half). Sorting by Size or % of folder puts the largest first and ranks folders
  and files together; the folder tree's tooltips give each folder's size and share of its parent.
- **Compare Catalogs** (Ctrl+D): loads a first (older) and a second (newer) catalog. The toolbar
  toggles **Removed**, **Added**, **Modified** and **Unchanged** choose what the explorer shows; they
  can be combined. Every file carries a badge for its change. A folder gets a green dot when it is
  new (only in the second catalog), a red dot when it was removed (only in the first), and a half
  green, half red dot for a mix of changes inside. And
  the table shows both sides' size, time and hash; a folder's *Size (1st)* and *Size (2nd)* are the
  bytes of its shown files in each catalog, so sorting by either ranks the folders by that catalog
  (a folder missing from it last). A file in both catalogs is modified according to
  either **path + hash** or **path + size + modification time**, switchable at any time. Rows with no
  hash are compared by size and time.
- **Base folders**: each catalog of a comparison can be narrowed to one of its folders (typed, or
  chosen from the catalog's folder tree with *Choose…*); a folder that is not in its catalog is
  reported before the dialog closes. Only the files below it are compared, with
  paths relative to it, so e.g. `/Photos` of one disk can be compared with `/Backup/Photos` of
  another. The toolbar buttons right of *Modified by* (and the View menu) change the base folders of
  the open comparison without reading the CSV files again.
- **Tabs**: every catalog and every comparison opens in a tab of its own, like documents in
  Notepad++. Close a tab with its **×**, a middle click, Ctrl+W, or its right-click menu (Close,
  Close Others, Close All); Ctrl+PageUp/PageDown switch tabs. Opening a CSV that is already open
  reloads it in its tab. A comparison tab keeps its own toggles, criterion and base folders.
- **Find** (Ctrl+F, or the magnifier button): finds the files and folders of the selected tab whose
  name contains a text, as in Notepad++. Options: **Case insensitive** and **Regex** (a Java regular
  expression, found anywhere in the name, e.g. `\.(jpe?g|png)$`). **Find All** lists the hits in the
  **Search results** pane at the bottom (F7 shows or hides it), newest search first, with the match
  highlighted. Clicking a hit (or Enter) shows it in the explorer: a folder is opened, a file is
  selected in its folder. In a comparison only the changes shown in the toolbar are searched. A search
  lists at most 100,000 hits; right-click a hit to copy names or paths, or to remove searches.
- **Treemap** (Ctrl+T, or the Treemap toggle): shows the current folder as a treemap in place of
  the details table, like WinDirStat. Every file below it is a rectangle with an area proportional to
  its size, nested in the rectangles of its folders, so the largest files and folders are the largest
  areas. Files are coloured by kind (video, images, audio, archives and disk images, documents,
  programs and code, other), and in a comparison by change; the legend below gives each colour's
  total. Hovering shows a file's or folder's path, size and share; a click (or an arrow key, which
  moves to the neighbouring rectangle in the same folder) selects it, in the details table too. A double click
  (or Enter) opens what was clicked, as in the details table: a folder opens, a file opens its folder
  with the file selected; Back/Up return. Right-click to open the same way, show the item in the
  details table, or copy its name or path. Rectangles too small
  to see are left out, and the layout is made in the background, so it stays quick for catalogs with
  hundreds of thousands of files. Each tab keeps its own choice of view.
- **Largest Items** (F8, or the Largest Items toggle, which also hides the pane again): lists the largest files and the largest folders
  below the current folder, at any depth, in a pane at the bottom (next to the search results when
  both are open). Each item shows its size and its share of that folder as a bar. A folder whose
  bytes are all in one sub-folder is left out, so the same big folder is not listed again for each
  of its parents. Choose the top 100, 1,000 or 10,000; *Current Folder* ranks the folder shown now.
  Clicking an item (or Enter) shows it in the explorer; right-click to copy names or paths. In a
  comparison only the changes shown in the toolbar are ranked, and the list follows the toggles.
  Closing the tab of the list shows the largest items of the tab selected next.
- Drop one CSV on the window to open it, two to compare them, or a folder to create a catalog of it.

For catalogs with millions of files, give the JVM more memory, e.g. `java -Xmx4g -jar ...`.

## Origin

`FolderToCsv` and its tests were copied from `pd-commons` (`com.pd.utils`). They now live in
`com.pd.diskcatalog.core`, with a progress/cancellation `Listener` added for the GUI.
