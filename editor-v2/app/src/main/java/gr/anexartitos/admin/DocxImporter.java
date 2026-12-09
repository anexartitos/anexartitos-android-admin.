package gr.anexartitos.admin;

import android.content.ContentResolver;
import android.net.Uri;

import org.json.JSONObject;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Minimal, offline-friendly DOCX importer for news stories: text, bold/italic,
 * simple headings, links, tables and inline photos. Not a full Word layout engine.
 * Embedded photos are uploaded to WordPress when the user explicitly imports DOCX.
 */
public final class DocxImporter {
    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String P = "http://schemas.openxmlformats.org/package/2006/relationships";
    private static final int MAX_DOCUMENT_BYTES = 24 * 1024 * 1024;
    private static final int MAX_UNCOMPRESSED_BYTES = 48 * 1024 * 1024;
    private static final int MAX_IMAGES = 18;

    private DocxImporter() { }

    public static String importDocx(ContentResolver resolver, Uri source, WordPressApi api) throws Exception {
        Map<String, byte[]> archive = new HashMap<>();
        long uncompressedTotal = 0;
        int files = 0;
        try (InputStream input = resolver.openInputStream(source)) {
            if (input == null) throw new IOException("Δεν ήταν δυνατό το άνοιγμα του Word αρχείου.");
            // Bound compressed bytes before unzipping, so huge inputs do not exhaust storage.
            ByteArrayOutputStream zipped = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = input.read(buf)) != -1) {
                if (zipped.size() + n > MAX_DOCUMENT_BYTES)
                    throw new IOException("Το αρχείο Word ξεπερνά τα 24 MB.");
                zipped.write(buf, 0, n);
            }
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipped.toByteArray()))) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.isDirectory()) continue;
                    if (++files > 500) throw new IOException("Το αρχείο Word έχει υπερβολικά πολλά στοιχεία.");
                    String name = entry.getName();
                    if (name.startsWith("/") || name.contains("..") || name.contains("\\"))
                        throw new IOException("Μη έγκυρο αρχείο Word.");
                    boolean relevant = name.equals("word/document.xml") ||
                            name.equals("word/_rels/document.xml.rels") || name.startsWith("word/media/");
                    ByteArrayOutputStream file = relevant ? new ByteArrayOutputStream() : null;
                    long entryCount = 0;
                    while ((n = zip.read(buf)) != -1) {
                        entryCount += n;
                        uncompressedTotal += n;
                        if (uncompressedTotal > MAX_UNCOMPRESSED_BYTES || entryCount > MAX_UNCOMPRESSED_BYTES)
                            throw new IOException("Το Word περιέχει υπερβολικά πολλά δεδομένα.");
                        if (relevant) file.write(buf, 0, n);
                    }
                    if (relevant) archive.put(name, file.toByteArray());
                    zip.closeEntry();
                }
            }
        }
        byte[] sourceXml = archive.get("word/document.xml");
        if (sourceXml == null) throw new IOException("Απαιτείται κανονικό αρχείο Word .docx (όχι .doc).");
        Document xml = parse(sourceXml);
        NodeList bodies = xml.getElementsByTagNameNS(W, "body");
        if (bodies.getLength() == 0) throw new IOException("Το Word δεν περιέχει κείμενο άρθρου.");

        Map<String, String> imageIds = new HashMap<>();
        Map<String, String> hyperlinkIds = new HashMap<>();
        byte[] rels = archive.get("word/_rels/document.xml.rels");
        if (rels != null) {
            Document relationships = parse(rels);
            NodeList links = relationships.getElementsByTagNameNS(P, "Relationship");
            for (int i = 0; i < links.getLength(); i++) {
                Element link = (Element) links.item(i);
                String id = link.getAttribute("Id");
                String target = link.getAttribute("Target");
                String type = link.getAttribute("Type");
                if (type.endsWith("/image") && !target.startsWith("/") && !target.contains("..")) {
                    String resolved = target.startsWith("word/") ? target : "word/" + target;
                    imageIds.put(id, resolved);
                }
                if (type.endsWith("/hyperlink") && "External".equals(link.getAttribute("TargetMode")) &&
                        (target.startsWith("https://") || target.startsWith("http://"))) {
                    hyperlinkIds.put(id, target);
                }
            }
        }
        ImportContext ctx = new ImportContext(api, archive, imageIds, hyperlinkIds);
        StringBuilder html = new StringBuilder();
        Node body = bodies.item(0);
        for (Node node = body.getFirstChild(); node != null; node = node.getNextSibling())
            appendBlock(node, html, ctx);
        if (html.length() == 0) throw new IOException("Το Word δεν περιέχει αναγνώσιμο κείμενο.");
        return html.toString();
    }

    private static Document parse(byte[] bytes) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        try { factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, ""); } catch (IllegalArgumentException ignored) { }
        try { factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, ""); } catch (IllegalArgumentException ignored) { }
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
    }

    private static void appendBlock(Node node, StringBuilder html, ImportContext ctx) throws Exception {
        if (is(node, W, "p")) {
            String style = "";
            NodeList pstyles = ((Element) node).getElementsByTagNameNS(W, "pStyle");
            if (pstyles.getLength() > 0) style = ((Element) pstyles.item(0)).getAttributeNS(W, "val");
            boolean heading = style.matches("(?i)(heading|titre|überschrift|title|subtitle)[0-9]*");
            String tag = heading ? "h2" : "p";
            StringBuilder contents = new StringBuilder();
            for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling())
                appendInline(child, contents, ctx);
            if (contents.length() > 0) html.append('<').append(tag).append('>')
                    .append(contents).append("</").append(tag).append('>');
        } else if (is(node, W, "tbl")) {
            // Turn Word tables into readable text instead of silently dropping them.
            for (Node row = node.getFirstChild(); row != null; row = row.getNextSibling()) {
                if (!is(row, W, "tr")) continue;
                StringBuilder line = new StringBuilder();
                for (Node cell = row.getFirstChild(); cell != null; cell = cell.getNextSibling()) {
                    if (!is(cell, W, "tc")) continue;
                    StringBuilder cellHtml = new StringBuilder();
                    for (Node p = cell.getFirstChild(); p != null; p = p.getNextSibling())
                        appendBlock(p, cellHtml, ctx);
                    if (cellHtml.length() > 0) {
                        if (line.length() > 0) line.append(" &nbsp; | &nbsp; ");
                        line.append(cellHtml.toString().replace("<p>", "").replace("</p>", " "));
                    }
                }
                if (line.length() > 0) html.append("<p>").append(line).append("</p>");
            }
        }
    }

    private static void appendInline(Node node, StringBuilder html, ImportContext ctx) throws Exception {
        if (is(node, W, "r")) {
            boolean bold = false, italic = false, underline = false;
            NodeList props = ((Element) node).getElementsByTagNameNS(W, "rPr");
            if (props.getLength() > 0) {
                Element e = (Element) props.item(0);
                bold = enabled(e, "b");
                italic = enabled(e, "i");
                underline = enabled(e, "u");
            }
            if (bold) html.append("<strong>");
            if (italic) html.append("<em>");
            if (underline) html.append("<u>");
            for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling()) {
                if (is(child, W, "t")) html.append(escape(child.getTextContent()));
                else if (is(child, W, "tab")) html.append(" &nbsp; ");
                else if (is(child, W, "br")) html.append("<br/>");
                else if (is(child, W, "drawing") || is(child, W, "pict")) appendImages(child, html, ctx);
            }
            if (underline) html.append("</u>");
            if (italic) html.append("</em>");
            if (bold) html.append("</strong>");
        } else if (is(node, W, "hyperlink")) {
            String ref = ((Element) node).getAttributeNS(R, "id");
            String url = ctx.hyperlinkIds.get(ref);
            if (url != null) html.append("<a href=\"").append(escape(url)).append("\">");
            for (Node child = node.getFirstChild(); child != null; child = child.getNextSibling())
                appendInline(child, html, ctx);
            if (url != null) html.append("</a>");
        }
    }

    private static void appendImages(Node drawing, StringBuilder html, ImportContext ctx) throws Exception {
        if (!(drawing instanceof Element)) return;
        NodeList images = ((Element) drawing).getElementsByTagNameNS(A, "blip");
        for (int i = 0; i < images.getLength(); i++) {
            String id = ((Element) images.item(i)).getAttributeNS(R, "embed");
            String url = ctx.uploadImage(id);
            if (url != null) html.append("<br/><img src=\"").append(escape(url)).append("\"/><br/>");
        }
    }

    private static boolean enabled(Element e, String name) {
        NodeList items = e.getElementsByTagNameNS(W, name);
        if (items.getLength() == 0) return false;
        String value = ((Element) items.item(0)).getAttributeNS(W, "val");
        return !value.equals("0") && !value.equalsIgnoreCase("false") && !value.equals("none");
    }

    private static boolean is(Node n, String namespace, String localName) {
        return n.getNodeType() == Node.ELEMENT_NODE && namespace.equals(n.getNamespaceURI()) &&
                localName.equals(n.getLocalName());
    }

    private static String escape(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static final class ImportContext {
        final WordPressApi api;
        final Map<String, byte[]> zip;
        final Map<String, String> imageIds, hyperlinkIds;
        final Map<String, String> uploaded = new HashMap<>();
        ImportContext(WordPressApi api, Map<String, byte[]> zip, Map<String, String> imageIds,
                      Map<String, String> hyperlinkIds) {
            this.api = api;
            this.zip = zip;
            this.imageIds = imageIds;
            this.hyperlinkIds = hyperlinkIds;
        }
        String uploadImage(String id) throws Exception {
            String path = imageIds.get(id);
            if (path == null) return null;
            if (uploaded.containsKey(id)) return uploaded.get(id);
            if (uploaded.size() >= MAX_IMAGES)
                throw new IOException("Το Word περιέχει πάνω από 18 εικόνες. Χώρισέ το σε μικρότερα αρχεία.");
            byte[] bytes = zip.get(path);
            if (bytes == null) return null;
            String lower = path.toLowerCase(java.util.Locale.ROOT);
            String mime;
            if (lower.endsWith(".png")) mime = "image/png";
            else if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) mime = "image/jpeg";
            else if (lower.endsWith(".gif")) mime = "image/gif";
            else if (lower.endsWith(".webp")) mime = "image/webp";
            else return null; // SVG/EMF/WMF not safely supported by WordPress media endpoint.
            String filename = path.substring(path.lastIndexOf('/') + 1);
            JSONObject media = api.uploadImage(bytes, mime, filename);
            String url = media.optString("source_url", "");
            if (!url.startsWith("https://"))
                throw new IOException("Η μεταφόρτωση της εικόνας δεν επέστρεψε ασφαλή διεύθυνση.");
            uploaded.put(id, url);
            return url;
        }
    }
}