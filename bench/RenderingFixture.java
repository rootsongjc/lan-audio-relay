package local.jbl.wifiaudio;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

final class RenderingFixture {
    private static final String TYPE = Dlna.RENDERING + "1";
    private static final String AV = "<service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>"
            + "<controlURL>/av</controlURL></service>";
    private static final String RCS = "<service><serviceType>" + TYPE + "</serviceType>"
            + "<controlURL>/render</controlURL><SCPDURL>/volume.xml</SCPDURL></service>";
    private static final String SCPD = "<scpd><actionList><action><name>GetVolume</name></action>"
            + "<action><name>SetVolume</name></action></actionList><serviceStateTable>"
            + "<stateVariable><name>Volume</name><allowedValueRange><minimum>0</minimum>"
            + "<maximum>35</maximum><step>2</step></allowedValueRange></stateVariable>"
            + "<stateVariable><name>A_ARG_TYPE_Channel</name><allowedValueList>"
            + "<allowedValue>Master</allowedValue></allowedValueList></stateVariable></serviceStateTable></scpd>";

    public static void main(String[] args) throws Exception {
        Inet4Address ip = (Inet4Address) InetAddress.getByName("127.0.0.1");
        Dlna.Wifi wifi = new Dlna.Wifi(new android.net.Network(), ip, 8);
        AtomicInteger level = new AtomicInteger(10);
        AtomicInteger sets = new AtomicInteger();
        AtomicInteger gets = new AtomicInteger();
        AtomicReference<String> fault = new AtomicReference<>("");
        HttpServer http = HttpServer.create(new InetSocketAddress(ip, 0), 0);
        http.createContext("/volume.xml", exchange -> reply(exchange, 200, SCPD));
        http.createContext("/render", exchange -> {
            String action = exchange.getRequestHeaders().getFirst("SOAPAction");
            String payload = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (!payload.contains("<InstanceID>0</InstanceID><Channel>Master</Channel>")) {
                reply(exchange, 400, "");
            } else if (("\"" + TYPE + "#GetVolume\"").equals(action)) {
                gets.incrementAndGet();
                if ("get".equals(fault.get()) || ("readback".equals(fault.get()) && level.get() == 12)) {
                    reply(exchange, 500, "<errorCode>501</errorCode>");
                } else {
                    reply(exchange, 200, response("GetVolume", "<CurrentVolume>" + level.get() + "</CurrentVolume>"));
                }
            } else if (("\"" + TYPE + "#SetVolume\"").equals(action)
                    && payload.contains("<DesiredVolume>12</DesiredVolume>")) {
                sets.incrementAndGet();
                if ("set".equals(fault.get())) {
                    reply(exchange, 500, "<errorCode>601</errorCode>");
                } else {
                    level.set("mismatch".equals(fault.get()) ? 11 : 12);
                    reply(exchange, 200, response("SetVolume", ""));
                }
            } else {
                reply(exchange, 400, "");
            }
        });
        http.start();
        try {
            URI description = URI.create("http://127.0.0.1:" + http.getAddress().getPort() + "/device.xml");
            Dlna.Renderer renderer = parse(wifi, ip, description, device(AV + RCS));
            require(renderer != null && renderer.volume != null, "same-device RenderingControl service");
            Dlna.Renderer absent = parse(wifi, ip, description, device(AV) + device(RCS));
            require(absent.volume == null && absent.volumeIssue.contains("未公布"), "ignore sibling service");
            Dlna.Renderer invalid = parse(wifi, ip, description,
                    device(AV + RCS.replace("<SCPDURL>/volume.xml</SCPDURL>", "")));
            require(invalid.volume == null && invalid.volumeIssue.contains("SCPD"), "diagnose invalid SCPD advertisement");
            require(parse(wifi, ip, description, device(AV + RCS.replace("/render",
                    "http://192.0.2.1/render"))).volume == null, "reject alternate control host");
            require(parse(wifi, ip, description,
                    device(AV + RCS.replace("/volume.xml", "http://192.0.2.1/volume.xml"))).volume == null,
                    "reject alternate SCPD host");
            RenderingVolume.Capability capability = RenderingVolume.readCapability(renderer);
            require(capability.get && capability.set, "advertised Get and Set");
            require(RenderingVolume.get(renderer) == 10 && sets.get() == 0, "Get does not change volume");
            require(capability.range.valueAt(capability.range.lastIndex()) == 34, "bound to advertised step");
            require(RenderingVolume.setTarget(renderer, capability, 10, 12) == 12 && sets.get() == 1,
                    "explicit Set and readback");
            require(RenderingVolume.setTarget(renderer, capability, 10, 12) == 12 && sets.get() == 1,
                    "already at target: no replay");
            try {
                RenderingVolume.setTarget(renderer, capability, 10, 14);
                throw new AssertionError("Stale adjustment applied");
            } catch (RenderingVolume.Failure expected) {
                require(expected.confirmedVolume == 12 && sets.get() == 1, "stale adjustment must not be sent");
            }
            try {
                RenderingVolume.setTarget(renderer, capability, 12, 13);
                throw new AssertionError("Off-grid adjustment applied");
            } catch (RenderingVolume.Failure expected) {
                require(sets.get() == 1, "off-grid adjustment must not be sent");
            }
            for (String[] scenario : new String[][] {
                    {"get", "GetVolume 读取失败"}, {"set", "SetVolume 写入未确认"},
                    {"readback", "GetVolume 回读失败"}, {"mismatch", "回读不一致"}}) {
                level.set(10);
                fault.set(scenario[0]);
                int previousWrites = sets.get();
                int previousReads = gets.get();
                try {
                    RenderingVolume.setTarget(renderer, capability, 10, 12);
                    throw new AssertionError("Missing failure " + scenario[0]);
                } catch (RenderingVolume.Failure expected) {
                    require(expected.getMessage().contains(scenario[1]), expected.getMessage());
                }
                require(sets.get() == previousWrites + ("get".equals(scenario[0]) ? 0 : 1),
                        "failed operations must not repeat a write");
                int expectedReads = "readback".equals(scenario[0]) || "mismatch".equals(scenario[0]) ? 2 : 1;
                require(gets.get() == previousReads + expectedReads, "non-EOF errors must not repeat a read");
            }
            fault.set("");
            require(!RenderingVolume.parseCapability(bytes(SCPD.replace("SetVolume", "Unknown"))).set,
                    "Set unavailable remains read-only");
            require(!RenderingVolume.parseCapability(bytes(SCPD.replace("Master", "LF"))).get, "no Master channel");
            require(!RenderingVolume.parseCapability(bytes(SCPD.replace("<maximum>35</maximum>", ""))).set,
                    "missing volume range");
            try {
                RenderingVolume.parseResponse(bytes(response("GetVolume", "<CurrentVolume>-1</CurrentVolume>")),
                        "GetVolumeResponse");
                throw new AssertionError("Invalid volume accepted");
            } catch (IOException expected) { }
            System.out.println("RenderingControl fixture passed advertisement, endpoint scoping, action and range "
                    + "validation, SOAP Get/Set/readback, and rejection cases.");
        } finally {
            http.stop(0);
        }
    }

    private static Dlna.Renderer parse(Dlna.Wifi wifi, Inet4Address ip, URI uri, String devices) throws Exception {
        return Dlna.parseDescription(wifi, uri, ip, bytes("<root>" + devices + "</root>"));
    }

    private static String device(String services) {
        return "<device><friendlyName>Fixture</friendlyName><serviceList>" + services + "</serviceList></device>";
    }

    private static String response(String action, String fields) {
        return "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body>"
                + "<u:" + action + "Response xmlns:u=\"" + TYPE + "\">" + fields + "</u:" + action
                + "Response></s:Body></s:Envelope>";
    }

    private static void reply(HttpExchange exchange, int status, String text) throws IOException {
        byte[] body = bytes(text);
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream output = exchange.getResponseBody()) { output.write(body); }
    }

    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
