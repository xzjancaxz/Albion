package com.dsh.albiontracker.tests;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/** Lectura de los archivos del proyecto desde las pruebas (UTF-8). */
final class Fs {

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private Fs() {
    }

    static String read(String relativePath) throws IOException {
        Path path = Paths.get(relativePath);
        if (!Files.isRegularFile(path)) {
            throw new IOException("no existe el archivo " + path.toAbsolutePath());
        }
        return new String(Files.readAllBytes(path), UTF8);
    }

    /** Líneas de un archivo, sin la marca de fin de línea. */
    static List<String> lines(String relativePath) throws IOException {
        List<String> out = new ArrayList<String>();
        String text = read(relativePath);
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                String line = text.substring(start, i);
                if (line.endsWith("\r")) {
                    line = line.substring(0, line.length() - 1);
                }
                out.add(line);
                start = i + 1;
            }
        }
        if (start < text.length()) {
            String line = text.substring(start);
            if (line.endsWith("\r")) {
                line = line.substring(0, line.length() - 1);
            }
            out.add(line);
        }
        return out;
    }

    /** Archivos de un directorio con una extensión concreta (orden alfabético). */
    static List<String> list(String relativeDir, String suffix) throws IOException {
        List<String> out = new ArrayList<String>();
        Path dir = Paths.get(relativeDir);
        if (!Files.isDirectory(dir)) {
            throw new IOException("no existe el directorio " + dir.toAbsolutePath());
        }
        java.io.File[] files = dir.toFile().listFiles();
        if (files == null) {
            return out;
        }
        java.util.Arrays.sort(files);
        for (int i = 0; i < files.length; i++) {
            if (files[i].isFile() && files[i].getName().endsWith(suffix)) {
                out.add(relativeDir + "/" + files[i].getName());
            }
        }
        return out;
    }
}
