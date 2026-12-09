package com.prdmanage.module.file;

import java.io.IOException;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import javax.xml.namespace.QName;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.apache.commons.io.input.BoundedInputStream;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.springframework.stereotype.Component;

@Component
class AdjustmentAttachmentFormat {
    private static final String PDF = "application/pdf";
    private static final String DOC = "application/msword";
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final Map<String, String> EXTENSIONS = Map.of(
            "pdf", PDF, "doc", "application/x-ole-storage", "docx", "application/zip",
            "png", "image/png", "jpg", "image/jpeg", "jpeg", "image/jpeg", "webp", "image/webp");
    private static final long MIB = 1_048_576;
    private static final long MAX_PACKAGE_BYTES = 256 * MIB;
    private static final long MAX_ENTRY_BYTES = 128 * MIB;
    private static final long MAX_METADATA_BYTES = 2 * MIB;
    private static final long MAX_DOCUMENT_XML_BYTES = 64 * MIB;
    private static final int MAX_XML_DEPTH = 256;
    private static final String RELATIONSHIPS = "http://schemas.openxmlformats.org/package/2006/relationships";
    private static final String TYPES = "http://schemas.openxmlformats.org/package/2006/content-types";
    private static final String OFFICE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument";
    private static final String STRICT_OFFICE = "http://purl.oclc.org/ooxml/officeDocument/relationships/officeDocument";
    private static final String WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String STRICT_WORD = "http://purl.oclc.org/ooxml/wordprocessingml/main";
    private static final String WORD_MAIN = "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";

    private final ImagePreview images;

    AdjustmentAttachmentFormat(ImagePreview images) {
        this.images = images;
    }

    static String mediaType(String name, String detected) {
        int dot = name.lastIndexOf('.');
        String extension = dot < 1 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (!detected.equals(EXTENSIONS.get(extension))) throw FileErrors.invalidFormat();
        return switch (extension) {
            case "doc" -> DOC;
            case "docx" -> DOCX;
            default -> detected;
        };
    }

    void verify(Path staged, String mediaType) {
        try {
            switch (mediaType) {
                case PDF -> pdf(staged);
                case DOC -> doc(staged);
                case DOCX -> docx(staged);
                default -> images.dimensions(Files.newInputStream(staged, LinkOption.NOFOLLOW_LINKS));
            }
        } catch (IOException | XMLStreamException | RuntimeException invalid) {
            throw FileErrors.invalidFormat();
        }
    }

    private static void pdf(Path staged) throws IOException {
        long size = Files.size(staged);
        try (var input = Files.newInputStream(staged, LinkOption.NOFOLLOW_LINKS)) {
            String header = new String(input.readNBytes(8), StandardCharsets.US_ASCII);
            if (!header.matches("%PDF-(1\\.[0-7]|2\\.0)")) throw FileErrors.invalidFormat();
            input.skipNBytes(Math.max(0, size - 4096 - 8));
            String tail = new String(input.readAllBytes(), StandardCharsets.US_ASCII).stripTrailing();
            if (!tail.endsWith("%%EOF")) throw FileErrors.invalidFormat();
        }
    }

    private static void doc(Path staged) throws IOException {
        try (var channel = FileChannel.open(staged, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
             var file = new POIFSFileSystem(channel, true, false);
             var document = file.createDocumentInputStream("WordDocument")) {
            if (document.read() != 0xec || document.read() != 0xa5) throw FileErrors.invalidFormat();
        }
    }

    private static void docx(Path staged) throws IOException, XMLStreamException {
        AttachmentZipDirectory.check(staged);
        try (var zip = new ZipSecureFile(staged.toFile())) {
            checkEntries(zip);
            var relationships = new MainRelationship();
            xml(zip, "_rels/.rels", MAX_METADATA_BYTES, new QName(RELATIONSHIPS, "Relationships"),
                    relationships::read);
            if (relationships.part == null) throw FileErrors.invalidFormat();
            var types = new MainContentType(relationships.part);
            xml(zip, "[Content_Types].xml", MAX_METADATA_BYTES, new QName(TYPES, "Types"), types::read);
            if (!WORD_MAIN.equals(types.mime())) throw FileErrors.invalidFormat();
            xml(zip, relationships.part, MAX_DOCUMENT_XML_BYTES, new QName(WORD, "document"), child -> {});
        }
    }

    private static void checkEntries(ZipSecureFile zip) {
        var names = new HashSet<String>();
        long total = 0;
        var entries = zip.getEntries();
        while (entries.hasMoreElements()) {
            var entry = entries.nextElement();
            if (!names.add(entry.getName()) || names.size() > AttachmentZipDirectory.MAX_ENTRIES) {
                throw FileErrors.invalidFormat();
            }
            long size = entry.getSize();
            long compressed = entry.getCompressedSize();
            if (size < 0 || compressed < 0 || size > MAX_ENTRY_BYTES
                    || size > ZipSecureFile.getGraceEntrySize() && compressed < size * ZipSecureFile.getMinInflateRatio()) {
                throw FileErrors.invalidFormat();
            }
            total += size;
            if (total > MAX_PACKAGE_BYTES) throw FileErrors.invalidFormat();
        }
    }

    private static void xml(ZipSecureFile zip, String name, long limit, QName root, Consumer<XMLStreamReader> child)
            throws IOException, XMLStreamException {
        var entry = zip.getEntry(name);
        if (entry == null || entry.isDirectory() || entry.getSize() > limit) throw FileErrors.invalidFormat();
        var factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        try (var input = BoundedInputStream.builder().setInputStream(zip.getInputStream(entry))
                .setMaxCount(limit + 1).get()) {
            var reader = factory.createXMLStreamReader(input);
            try {
                verifyXml(reader, root, child);
                if (input.getCount() > limit) throw FileErrors.invalidFormat();
            } finally {
                reader.close();
            }
        }
    }

    private static void verifyXml(XMLStreamReader reader, QName root, Consumer<XMLStreamReader> child)
            throws XMLStreamException {
        int depth = 0;
        while (reader.hasNext()) {
            switch (reader.next()) {
                case XMLStreamConstants.START_ELEMENT -> {
                    if (depth >= MAX_XML_DEPTH) throw FileErrors.invalidFormat();
                    if (depth == 0 && !sameRoot(root, reader.getName())) throw FileErrors.invalidFormat();
                    if (depth == 1) child.accept(reader);
                    depth++;
                }
                case XMLStreamConstants.END_ELEMENT -> depth--;
                case XMLStreamConstants.DTD, XMLStreamConstants.ENTITY_REFERENCE -> throw FileErrors.invalidFormat();
                default -> { }
            }
        }
    }

    private static boolean sameRoot(QName expected, QName actual) {
        return expected.equals(actual)
                || new QName(WORD, "document").equals(expected) && new QName(STRICT_WORD, "document").equals(actual);
    }

    private static String partName(String value) {
        if (value == null) throw FileErrors.invalidFormat();
        URI uri = URI.create(value);
        String path = uri.getPath();
        if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || path == null || path.indexOf('\\') >= 0) {
            throw FileErrors.invalidFormat();
        }
        String relative = path.startsWith("/") ? path.substring(1) : path;
        for (String segment : relative.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) throw FileErrors.invalidFormat();
        }
        return relative;
    }

    private static String attribute(XMLStreamReader reader, String name) {
        return reader.getAttributeValue(null, name);
    }

    private static final class MainRelationship {
        private String part;

        void read(XMLStreamReader reader) {
            if (!new QName(RELATIONSHIPS, "Relationship").equals(reader.getName())) return;
            String type = attribute(reader, "Type");
            if (!OFFICE.equals(type) && !STRICT_OFFICE.equals(type)) return;
            String mode = attribute(reader, "TargetMode");
            if (part != null || mode != null && !"Internal".equals(mode)) throw FileErrors.invalidFormat();
            part = partName(attribute(reader, "Target"));
        }
    }

    private static final class MainContentType {
        private final String part;
        private String overrideType;
        private String defaultType;

        MainContentType(String part) {
            this.part = part;
        }

        void read(XMLStreamReader reader) {
            String type = attribute(reader, "ContentType");
            if (new QName(TYPES, "Override").equals(reader.getName())
                    && part.equals(partName(attribute(reader, "PartName")))) {
                if (overrideType != null || type == null) throw FileErrors.invalidFormat();
                overrideType = type;
            }
            if (new QName(TYPES, "Default").equals(reader.getName())) {
                String extension = attribute(reader, "Extension");
                if (extension != null && part.toLowerCase(Locale.ROOT).endsWith("." + extension.toLowerCase(Locale.ROOT))) {
                    if (defaultType != null || type == null) throw FileErrors.invalidFormat();
                    defaultType = type;
                }
            }
        }

        String mime() {
            return overrideType == null ? defaultType : overrideType;
        }
    }
}
