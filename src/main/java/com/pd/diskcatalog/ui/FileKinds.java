package com.pd.diskcatalog.ui;

import java.awt.Color;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Kinds of files by extension, each with the colour its files get in the treemap. */
final class FileKinds {

    enum Kind {
        IMAGES("Images", new Color(0x66BB6A),
                "jpg jpeg png gif bmp tif tiff webp heic heif svg ico psd raw cr2 cr3 nef arw dng orf rw2 raf srw xcf"),
        VIDEO("Video", new Color(0xEF5350),
                "mp4 m4v mov avi mkv wmv flv webm mpg mpeg mts m2ts ts 3gp vob ogv"),
        AUDIO("Audio", new Color(0xAB47BC),
                "mp3 flac wav aac m4a ogg oga opus wma aiff aif alac mid midi"),
        ARCHIVES("Archives & disk images", new Color(0x8D6E63),
                "zip 7z rar tar gz tgz bz2 xz zst cab iso img vhd vhdx vmdk dmg wim esd bak"),
        DOCUMENTS("Documents", new Color(0x42A5F5),
                "pdf doc docx xls xlsx ppt pptx odt ods odp rtf txt md csv epub mobi djvu htm html xml json"),
        PROGRAMS("Programs & code", new Color(0x26A69A),
                "exe dll msi sys jar class java js ts py c cpp h cs go rs rb php sh bat ps1 so dylib apk"),
        OTHER("Other", new Color(0xBDBDBD), "");

        final String label;
        final Color color;
        final String extensions;

        Kind(String label, Color color, String extensions) {
            this.label = label;
            this.color = color;
            this.extensions = extensions;
        }
    }

    private static final Map<String, Kind> BY_EXTENSION = new HashMap<>();

    static {
        for (Kind k : Kind.values()) {
            if (k.extensions.isEmpty()) continue;
            for (String e : k.extensions.split(" ")) BY_EXTENSION.put(e, k);
        }
    }

    private FileKinds() {
    }

    /** The kind of a file with the extension (without the dot, any case). */
    static Kind of(String extension) {
        Kind k = BY_EXTENSION.get(extension.toLowerCase(Locale.ROOT));
        return k != null ? k : Kind.OTHER;
    }
}
