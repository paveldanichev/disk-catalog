package com.pd.diskcatalog.ui;

import com.pd.diskcatalog.model.DiffStatus;
import com.pd.diskcatalog.model.FileEntry;
import com.pd.diskcatalog.model.FileInfo;
import com.pd.diskcatalog.model.FolderNode;

import javax.swing.table.AbstractTableModel;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * The "Details" view of one folder: its sub-folders, then its files. Sorting is done here rather
 * than by a row sorter so that folders stay above files in both directions, as in Explorer.
 */
final class DetailsTableModel extends AbstractTableModel {

    /** The columns; which of them are used depends on whether a comparison is shown. */
    enum Column {
        NAME("Name", 280),
        CHANGE("Change", 150),
        SIZE("Size", 90),
        SIZE_1("Size (1st)", 90),
        SIZE_2("Size (2nd)", 90),
        SHARE("% of folder", 130),
        MODIFIED("Date modified", 140),
        MODIFIED_1("Modified (1st)", 140),
        MODIFIED_2("Modified (2nd)", 140),
        TYPE("Type", 110),
        ITEMS("Files", 70),
        SHA256("SHA-256", 470),
        SHA256_1("SHA-256 (1st)", 470),
        SHA256_2("SHA-256 (2nd)", 470);

        final String title;
        final int width;

        Column(String title, int width) {
            this.title = title;
            this.width = width;
        }

        boolean isRightAligned() {
            return this == SIZE || this == SIZE_1 || this == SIZE_2 || this == SHARE || this == ITEMS;
        }

        /** Whether the column sorts by size, so that folders and files are ranked together. */
        boolean isSizeColumn() {
            return this == SIZE || this == SIZE_1 || this == SIZE_2 || this == SHARE;
        }

        /** Whether a first click sorts the largest values first. */
        boolean sortsDescendingFirst() {
            return isSizeColumn() || this == ITEMS;
        }
    }

    static final List<Column> BROWSE_COLUMNS = List.of(
            Column.NAME, Column.SIZE, Column.SHARE, Column.MODIFIED, Column.TYPE, Column.ITEMS, Column.SHA256);
    static final List<Column> COMPARE_COLUMNS = List.of(
            Column.NAME, Column.CHANGE, Column.SIZE_1, Column.SIZE_2, Column.SHARE, Column.MODIFIED_1, Column.MODIFIED_2,
            Column.TYPE, Column.ITEMS, Column.SHA256_1, Column.SHA256_2);

    private List<Column> columns = BROWSE_COLUMNS;
    private final List<Object> rows = new ArrayList<>();
    private FolderNode folder;
    private Set<DiffStatus> shown;
    private int sortColumn = 0;
    private boolean ascending = true;

    List<Column> columns() {
        return columns;
    }

    /** Switches between the browse and the comparison columns. */
    void setColumns(List<Column> columns) {
        if (this.columns.equals(columns)) return;
        this.columns = columns;
        sortColumn = 0;
        ascending = true;
        fireTableStructureChanged();
    }

    /** Shows the visible content of folder (nothing for null). */
    void setFolder(FolderNode folder, Set<DiffStatus> shown) {
        this.folder = folder;
        this.shown = shown;
        rows.clear();
        if (folder != null) {
            rows.addAll(folder.visibleFolders(shown));
            rows.addAll(folder.visibleFiles(shown));
            sortRows();
        }
        fireTableDataChanged();
    }

    FolderNode folder() {
        return folder;
    }

    Set<DiffStatus> shown() {
        return shown;
    }

    Object rowAt(int row) {
        return rows.get(row);
    }

    int indexOf(Object value) {
        return rows.indexOf(value);
    }

    int sortColumn() {
        return sortColumn;
    }

    boolean isAscending() {
        return ascending;
    }

    /**
     * Sorts by the column, or reverses the order when it is already the sort column. Sizes and
     * file counts sort the largest first on the first click.
     */
    void sortBy(int column) {
        if (column == sortColumn) {
            ascending = !ascending;
        } else {
            sortColumn = column;
            ascending = !columns.get(column).sortsDescendingFirst();
        }
        sortRows();
        fireTableDataChanged();
    }

    private void sortRows() {
        Column c = columns.get(sortColumn);
        int dir = ascending ? 1 : -1;
        Comparator<Object> order = (a, b) -> {
            Object ka = sortKey(a, c);
            Object kb = sortKey(b, c);
            if (ka == null || kb == null) {
                if (ka != kb) return ka == null ? 1 : -1; // unknown values last in both directions
            } else {
                int r = compareValues(ka, kb);
                if (r != 0) return dir * r;
            }
            return dir * FolderNode.NAME_ORDER.compare(name(a), name(b));
        };
        if (c.isSizeColumn()) {
            rows.sort(order); // folders and files ranked together, so the largest come first
            return;
        }
        Comparator<Object> foldersFirst = Comparator.comparingInt(o -> o instanceof FolderNode ? 0 : 1);
        rows.sort(foldersFirst.thenComparing(order));
    }

    /** The bytes of a row: everything below a folder (what is shown of it), or the file's size. */
    long size(Object row) {
        return row instanceof FolderNode f ? f.totalSize(shown) : ((FileEntry) row).current().sizeOrZero();
    }

    /** The share of the shown folder's bytes a row takes, between 0 and 1. */
    double share(Object row) {
        if (folder == null) return 0;
        long total = folder.totalSize(shown);
        return total <= 0 ? 0 : (double) size(row) / total;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int compareValues(Object a, Object b) {
        if (a instanceof String sa && b instanceof String sb) return FolderNode.NAME_ORDER.compare(sa, sb);
        return ((Comparable) a).compareTo(b);
    }

    static String name(Object row) {
        return row instanceof FolderNode f ? f.name() : ((FileEntry) row).name();
    }

    /** The value a column sorts by. */
    private Object sortKey(Object row, Column c) {
        if (row instanceof FolderNode f) {
            return switch (c) {
                case NAME -> f.name();
                case SIZE, SHARE -> f.totalSize(shown);
                case SIZE_1 -> f.sideSize(shown, false); // null when the folder is new: sorted last
                case SIZE_2 -> f.sideSize(shown, true);
                case ITEMS -> (long) f.totalFiles(shown);
                case CHANGE -> changeSortKey(f);
                case MODIFIED, MODIFIED_1, MODIFIED_2 -> folderModified(f, c);
                default -> null;
            };
        }
        FileEntry e = (FileEntry) row;
        return switch (c) {
            case NAME -> e.name();
            case CHANGE -> e.status() == null ? null : e.status().ordinal();
            case SIZE -> e.current().size();
            case SIZE_1 -> e.first() == null ? null : e.first().size();
            case SIZE_2 -> e.second() == null ? null : e.second().size();
            case SHARE -> e.current().size(); // unknown sizes last, like the Size column
            case MODIFIED -> e.current().modified();
            case MODIFIED_1 -> e.first() == null ? null : e.first().modified();
            case MODIFIED_2 -> e.second() == null ? null : e.second().modified();
            case TYPE -> typeName(e);
            case ITEMS -> null;
            case SHA256 -> e.current().sha256();
            case SHA256_1 -> e.first() == null ? null : e.first().sha256();
            case SHA256_2 -> e.second() == null ? null : e.second().sha256();
        };
    }

    /** Like the files: new folders, removed ones, mixed changes, then unchanged ones. */
    private static Integer changeSortKey(FolderNode f) {
        return f.status() == null ? null : f.status().ordinal();
    }

    @Override
    public int getRowCount() {
        return rows.size();
    }

    @Override
    public int getColumnCount() {
        return columns.size();
    }

    @Override
    public String getColumnName(int column) {
        return columns.get(column).title;
    }

    @Override
    public Class<?> getColumnClass(int columnIndex) {
        return Object.class;
    }

    /** The text of a cell (the renderer adds icons and colours). */
    @Override
    public Object getValueAt(int rowIndex, int columnIndex) {
        Object row = rows.get(rowIndex);
        Column c = columns.get(columnIndex);
        if (c == Column.SHARE) {
            boolean unknown = row instanceof FileEntry e && e.current().size() == null;
            return unknown ? "" : SizeBars.percent(share(row)); // blank like its Size cell
        }
        if (row instanceof FolderNode f) return folderText(f, c);
        return fileText((FileEntry) row, c);
    }

    private String folderText(FolderNode f, Column c) {
        return switch (c) {
            case NAME -> f.name();
            case TYPE -> "File folder";
            case SIZE -> Formats.size(f.totalSize(shown));
            case SIZE_1, SIZE_2 -> {
                Long size = f.sideSize(shown, c == Column.SIZE_2);
                yield size == null ? "" : Formats.size(size);
            }
            case ITEMS -> Formats.count(f.totalFiles(shown));
            case CHANGE -> changeSummary(f);
            case MODIFIED, MODIFIED_1, MODIFIED_2 -> {
                Instant t = folderModified(f, c);
                yield t == null ? "" : Formats.dateTime(t);
            }
            default -> "";
        };
    }

    /**
     * A folder's time in a Modified column: the newest time of the files below it, of the shown
     * files on that side in a comparison; null when there is none.
     */
    Instant folderModified(FolderNode f, Column c) {
        return switch (c) {
            case MODIFIED -> shown == null ? f.latestModified() : f.latestModified(shown, true);
            case MODIFIED_1 -> f.latestModified(shown, false);
            case MODIFIED_2 -> f.latestModified(shown, true);
            default -> null;
        };
    }

    /** E.g. "3 added, 1 removed" for the shown changes below the folder. */
    private String changeSummary(FolderNode f) {
        StringBuilder sb = new StringBuilder();
        for (DiffStatus s : DiffStatus.values()) {
            if (s == DiffStatus.UNCHANGED || (shown != null && !shown.contains(s))) continue;
            int n = f.totalFiles(s);
            if (n == 0) continue;
            if (!sb.isEmpty()) sb.append(", ");
            sb.append(Formats.count(n)).append(' ').append(s.label().toLowerCase(java.util.Locale.ROOT));
        }
        return sb.toString();
    }

    private static String fileText(FileEntry e, Column c) {
        return switch (c) {
            case NAME -> e.name();
            case CHANGE -> e.status() == null ? "" : e.status().label();
            case SIZE -> sizeText(e.current());
            case SIZE_1 -> sizeText(e.first());
            case SIZE_2 -> sizeText(e.second());
            case SHARE -> "";
            case MODIFIED -> timeText(e.current());
            case MODIFIED_1 -> timeText(e.first());
            case MODIFIED_2 -> timeText(e.second());
            case TYPE -> typeName(e);
            case ITEMS -> "";
            case SHA256 -> e.current().sha256();
            case SHA256_1 -> e.first() == null ? "" : e.first().sha256();
            case SHA256_2 -> e.second() == null ? "" : e.second().sha256();
        };
    }

    private static String sizeText(FileInfo info) {
        return info == null || info.size() == null ? "" : Formats.size(info.size());
    }

    private static String timeText(FileInfo info) {
        if (info == null) return "";
        Instant t = info.modified();
        return t == null ? "" : Formats.dateTime(t);
    }

    static String typeName(FileEntry e) {
        return e.extension().isEmpty() ? "File" : e.extension().toUpperCase(java.util.Locale.ROOT) + " File";
    }
}
