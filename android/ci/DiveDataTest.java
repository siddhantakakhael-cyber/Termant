package com.termant.app.dive;

import java.nio.charset.StandardCharsets;

/** Synthetic examples only; no personal dive data. Run on the JVM. */
public final class DiveDataTest {
    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static void reject(String xml) throws Exception {
        try { DiveData.parse(bytes(xml)); throw new AssertionError("Should reject " + xml); }
        catch (AssertionError e) { throw e; } catch (Exception expected) { }
    }
    public static void main(String[] args) throws Exception {
        String xml = "<Dive xmlns='http://schemas.datacontract.org/2004/07/Suunto.Diving.Dal'>" +
            "<DiveSamples><Dive.Sample><Depth>0.5</Depth><Time>2</Time><Temperature>18.5</Temperature></Dive.Sample>" +
            "<Dive.Sample><Depth>1</Depth><Time>4</Time><Temperature/></Dive.Sample>" +
            "<Dive.Sample><Depth>NaN</Depth><Time>6</Time></Dive.Sample></DiveSamples>" +
            "<StartTime>2024-01-01T12:00:00</StartTime><Mode>1</Mode><Duration>9</Duration><MaxDepth>1</MaxDepth></Dive>";
        DiveData d = DiveData.parse(bytes(xml));
        check(d.mode.equals("1") && d.maxDepth == 1 && d.duration == 9, "Do not filter non-freedive/shallow entries");
        check(d.samples.size() == 2 && d.samples.get(0).temperature == 18.5, "Samples parsed");
        check(Double.isNaN(d.samples.get(1).temperature), "Missing temperature is not zero");
        check(DiveData.parse(bytes("<Dive><StartTime>x</StartTime><Duration>0</Duration><MaxDepth>0</MaxDepth></Dive>")).samples.isEmpty(), "Empty profile");
        reject("<NotDive/>");
        reject("<Dive><StartTime>x</StartTime><Duration>NaN</Duration><MaxDepth>1</MaxDepth></Dive>");
        reject("<Dive><StartTime>x</StartTime><Duration>3</Duration><MaxDepth>-1</MaxDepth></Dive>");
        reject("<Dive><StartTime>x</StartTime><Duration>3</Duration><MaxDepth>1</MaxDepth>");
        reject("<!DOCTYPE Dive [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><Dive>&x;</Dive>");
        reject("<!DOCTYPE Dive [<!ENTITY x 'foo'>]><Dive>&x;</Dive>");
        String fake = "<Dive><Other><Dive.Sample><Time>0</Time><Depth>2</Depth></Dive.Sample></Other><StartTime>x</StartTime><Duration>3</Duration><MaxDepth>1</MaxDepth></Dive>";
        check(DiveData.parse(bytes(fake)).samples.isEmpty(), "Ignore sample outside DiveSamples");
        StringBuilder many = new StringBuilder("<Dive><DiveSamples>");
        for (int i=0; i<=DiveData.MAX_SAMPLES; i++) many.append("<Dive.Sample><Time>1</Time><Depth>1</Depth></Dive.Sample>");
        many.append("</DiveSamples><StartTime>x</StartTime><Duration>1</Duration><MaxDepth>1</MaxDepth></Dive>");
        try { DiveData.parse(bytes(many.toString())); throw new AssertionError("Sample limit"); } catch (org.xml.sax.SAXException expected) { }
        StringBuilder deep = new StringBuilder("<Dive>");
        for (int i=0; i<70; i++) deep.append("<a>");
        reject(deep.toString());
        byte[] tooLarge = new byte[DiveData.MAX_BYTES + 1];
        try { DiveData.parse(tooLarge); throw new AssertionError("Size limit"); } catch (java.io.IOException expected) { }
        System.out.println("DiveDataTest PASS");
    }
}
