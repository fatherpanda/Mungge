package com.fnthero.manhwacloud.metadata;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * XXE-hardened ComicInfo.xml parser extracting standard ComicRack/Kavita metadata fields.
 */
@Component
public class ComicInfoXmlParser {

    public ComicInfoMetadata parse(byte[] xmlBytes) throws IOException {
        if (xmlBytes == null || xmlBytes.length == 0) {
            throw new IOException("ComicInfo.xml content is empty");
        }

        Document document = parseSecurely(xmlBytes);
        Element root = document.getDocumentElement();
        if (root == null) {
            throw new IOException("ComicInfo.xml has no root element");
        }

        String title = getChildText(root, "Title");
        String series = getChildText(root, "Series");
        Double number = parseDoubleOrNull(getChildText(root, "Number"));
        Double volume = parseDoubleOrNull(getChildText(root, "Volume"));
        String writer = getChildText(root, "Writer");
        String penciller = getChildText(root, "Penciller");
        String publisher = getChildText(root, "Publisher");
        String summary = getChildText(root, "Summary");
        List<String> genres = parseCommaSeparated(getChildText(root, "Genre"));
        List<String> tags = parseCommaSeparated(getChildText(root, "Tags"));
        String ageRating = getChildText(root, "AgeRating");

        String mangaRaw = getChildText(root, "Manga");
        Boolean manga = null;
        Boolean rightToLeft = null;
        if (mangaRaw != null) {
            String normalized = mangaRaw.trim().toLowerCase(Locale.ROOT);
            if ("yesandrighttoleft".equals(normalized)) {
                manga = true;
                rightToLeft = true;
            } else if ("yes".equals(normalized)) {
                manga = true;
                rightToLeft = false;
            } else if ("no".equals(normalized)) {
                manga = false;
                rightToLeft = false;
            }
        }

        return new ComicInfoMetadata(
                title,
                series,
                number,
                volume,
                writer,
                penciller,
                publisher,
                summary,
                genres,
                tags,
                ageRating,
                manga,
                rightToLeft
        );
    }

    private static Document parseSecurely(byte[] xmlBytes) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);

            DocumentBuilder builder = factory.newDocumentBuilder();
            return builder.parse(new ByteArrayInputStream(xmlBytes));
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException("Failed to parse ComicInfo.xml safely: " + e.getMessage(), e);
        }
    }

    private static String getChildText(Element root, String tagName) {
        NodeList children = root.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE && tagName.equalsIgnoreCase(node.getNodeName())) {
                String text = node.getTextContent();
                if (text != null && !text.isBlank()) {
                    return text.trim();
                }
            }
        }
        return null;
    }

    private static Double parseDoubleOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static List<String> parseCommaSeparated(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList();
    }
}
