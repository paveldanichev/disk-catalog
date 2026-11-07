package com.pd.diskcatalog.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CreateCatalogDialogTest {

    @Test
    void csvIsNamedAfterTheLeafFolder() {
        assertEquals("2024_catalog.csv", CreateCatalogDialog.defaultCsvName(Path.of("photos", "2024")));
        assertEquals("My Photos_catalog.csv", CreateCatalogDialog.defaultCsvName(Path.of("My Photos")));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void csvOfAWholeDriveIsNamedAfterTheLetter() {
        assertEquals("C_catalog.csv", CreateCatalogDialog.defaultCsvName(Path.of("C:\\")));
        assertEquals("D_catalog.csv", CreateCatalogDialog.defaultCsvName(Path.of("D:")));
        assertEquals("E_catalog.csv", CreateCatalogDialog.defaultCsvName(Path.of("E:\\Photos\\..").normalize()));
    }

    @Test
    void csvGoesToAnExistingFolder() {
        Path docs = CreateCatalogDialog.documentsFolder();
        assertTrue(docs.isAbsolute(), docs.toString());
        assertTrue(Files.isDirectory(docs), docs.toString());
    }
}
