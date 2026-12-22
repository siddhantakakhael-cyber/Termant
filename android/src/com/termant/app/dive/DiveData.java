package com.termant.app.dive;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** Suunto's single-dive XML, parsed without Android dependencies. */
public final class DiveData {
    public static final int MAX_BYTES = 8 * 1024 * 1024;
    public static final int MAX_SAMPLES = 10000;
    public String start = "", mode = "";
    public double duration = Double.NaN, maxDepth = Double.NaN;
    public final List<Sample> samples = new ArrayList<>();
    public static final class Sample {
        public double time = Double.NaN, depth = Double.NaN, temperature = Double.NaN;
    }
    public static DiveData parse(byte[] bytes) throws Exception {
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw new IOException("File is empty or exceeds 8 MB");
        String xml = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        String upper = xml.toUpperCase(Locale.ROOT);
        if (xml.indexOf('\0') >= 0 || upper.contains("<!DOCTYPE") || upper.contains("<!ENTITY"))
            throw new IOException("DTD and entity declarations are not supported");
        SAXParserFactory factory = SAXParserFactory.newInstance();
        factory.setNamespaceAware(true);
        org.xml.sax.XMLReader reader = factory.newSAXParser().getXMLReader();
        reader.setEntityResolver((publicId, systemId) -> { throw new SAXException("External entities are not supported"); });
        Handler handler = new Handler();
        reader.setContentHandler(handler);
        reader.setErrorHandler(handler);
        reader.parse(new InputSource(new ByteArrayInputStream(bytes)));
        DiveData dive = handler.dive;
        if (!handler.root || dive.start.trim().isEmpty() || !Double.isFinite(dive.duration)
                || dive.duration < 0 || dive.duration > 1e9 || !Double.isFinite(dive.maxDepth) || dive.maxDepth < 0 || dive.maxDepth > 1e9)
            throw new IOException("Expected a Suunto Dive with start time, duration and maximum depth");
        return dive;
    }
    private static final class Handler extends DefaultHandler {
        final DiveData dive = new DiveData();
        final StringBuilder text = new StringBuilder();
        int level = 0; boolean root, samplesContainer; Sample sample;
        @Override public void startElement(String uri, String local, String qName, Attributes attrs) throws SAXException {
            level++;
            if (level > 64) throw new SAXException("XML nesting limit exceeded");
            String name = local.isEmpty() ? qName : local;
            if (level == 1) { if (!"Dive".equals(name)) throw new SAXException("Not a Dive XML file"); root = true; }
            if (level == 2 && "DiveSamples".equals(name)) samplesContainer = true;
            if (level == 3 && samplesContainer && "Dive.Sample".equals(name)) sample = new Sample();
            text.setLength(0);
        }
        @Override public void characters(char[] ch, int start, int length) throws SAXException {
            if (text.length() + length > MAX_BYTES) throw new SAXException("XML field too large");
            text.append(ch, start, length);
        }
        @Override public void endElement(String uri, String local, String qName) throws SAXException {
            String name = local.isEmpty() ? qName : local;
            String value = text.toString().trim();
            if (level == 2) {
                if (name.equals("StartTime")) dive.start = value;
                else if (name.equals("Mode")) dive.mode = value;
                else if (name.equals("Duration")) dive.duration = number(value);
                else if (name.equals("MaxDepth")) dive.maxDepth = number(value);
            } else if (level == 4 && sample != null) {
                if (name.equals("Time")) sample.time = number(value);
                else if (name.equals("Depth")) sample.depth = number(value);
                else if (name.equals("Temperature")) sample.temperature = number(value);
            } else if (level == 3 && name.equals("Dive.Sample") && sample != null) {
                if (Double.isFinite(sample.time) && sample.time >= 0 && sample.time <= 1e9 && Double.isFinite(sample.depth) && sample.depth >= 0 && sample.depth <= 1e9) {
                    if (!Double.isFinite(sample.temperature) || Math.abs(sample.temperature) > 1e9) sample.temperature = Double.NaN;
                    if (dive.samples.size() >= MAX_SAMPLES) throw new SAXException("Too many samples");
                    dive.samples.add(sample);
                }
                sample = null;
            }
            if (level == 2 && "DiveSamples".equals(name)) samplesContainer = false;
            level--; text.setLength(0);
        }
        private double number(String s) { try { return Double.parseDouble(s); } catch (NumberFormatException e) { return Double.NaN; } }
    }
}
