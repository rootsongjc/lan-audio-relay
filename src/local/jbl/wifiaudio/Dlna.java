package local.jbl.wifiaudio;

import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import android.util.Xml;
import android.net.wifi.WifiManager;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Dlna {
    private static final String RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1";
    private static final String TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:";
    static final String RENDERING = "urn:schemas-upnp-org:service:RenderingControl:";
    private static final String GROUP = "239.255.255.250";

    static final class Wifi {
        final Network network;
        final Inet4Address address;
        final int prefix;

        Wifi(Network network, Inet4Address address, int prefix) {
            this.network = network;
            this.address = address;
            this.prefix = prefix;
        }

        boolean contains(InetAddress other) {
            if (!(other instanceof Inet4Address) || !other.isSiteLocalAddress() || other.equals(address)) return false;
            byte[] left = address.getAddress();
            byte[] right = other.getAddress();
            for (int bit = 0; bit < prefix; bit++) {
                if (((left[bit / 8] ^ right[bit / 8]) & (128 >> (bit % 8))) != 0) return false;
            }
            return true;
        }
    }

    static final class Renderer {
        final Wifi wifi;
        final InetAddress ip;
        final URI control;
        final String name;
        final String service;
        final RenderingVolume.Endpoint volume;
        final String volumeIssue;

        Renderer(Wifi wifi, InetAddress ip, URI control, String name, String service) {
            this(wifi, ip, control, name, service, null, "未公布 RenderingControl");
        }

        Renderer(Wifi wifi, InetAddress ip, URI control, String name, String service, RenderingVolume.Endpoint volume,
                String volumeIssue) {
            this.wifi = wifi;
            this.ip = ip;
            this.control = control;
            this.name = name;
            this.service = service;
            this.volume = volume;
            this.volumeIssue = volumeIssue;
        }

        String label() { return name + " (" + ip.getHostAddress() + ")"; }
    }

    // Look for a local Wi-Fi network even when it is not Android’s default route.
    @SuppressWarnings("deprecation")
    static Wifi wifi(Context context) throws IOException {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            LinkProperties link = manager.getLinkProperties(network);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || link == null) continue;
            for (LinkAddress linkAddress : link.getLinkAddresses()) {
                InetAddress address = linkAddress.getAddress();
                if (address instanceof Inet4Address && address.isSiteLocalAddress()) {
                    return new Wifi(network, (Inet4Address) address, linkAddress.getPrefixLength());
                }
            }
        }
        throw new IOException("Connect to home Wi-Fi with a private IPv4 address.");
    }

    static List<Renderer> discover(Context context) throws Exception {
        Wifi wifi = wifi(context);
        Map<URI, InetAddress> locations = new LinkedHashMap<>();
        WifiManager manager = context.getApplicationContext().getSystemService(WifiManager.class);
        WifiManager.MulticastLock multicast = manager.createMulticastLock("jbl-dlna-discovery");
        multicast.acquire();
        try (DatagramSocket socket = new DatagramSocket(new InetSocketAddress(wifi.address, 0))) {
            wifi.network.bindSocket(socket);
            InetAddress group = InetAddress.getByName(GROUP);
            for (String target : new String[] { RENDERER, TRANSPORT + "1" }) {
                byte[] request = ("M-SEARCH * HTTP/1.1\r\nHOST: " + GROUP + ":1900\r\n"
                        + "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: " + target + "\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII);
                socket.send(new DatagramPacket(request, request.length, group, 1900));
            }
            long deadline = SystemClock.elapsedRealtime() + 3200;
            byte[] response = new byte[4096];
            while (locations.size() < 12) {
                long timeLeft = deadline - SystemClock.elapsedRealtime();
                if (timeLeft <= 0) break;
                socket.setSoTimeout((int) timeLeft);
                DatagramPacket packet = new DatagramPacket(response, response.length);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException timeout) {
                    break;
                }
                if (!wifi.contains(packet.getAddress())) continue;
                String headers = new String(response, 0, packet.getLength(), StandardCharsets.US_ASCII);
                if (!headers.startsWith("HTTP/1.1 200 ")) continue;
                for (String line : headers.split("\r?\n")) {
                    if (!line.regionMatches(true, 0, "LOCATION:", 0, 9)) continue;
                    try {
                        URI uri = new URI(line.substring(9).trim());
                        if (localHttp(uri, packet.getAddress())) locations.put(uri, packet.getAddress());
                    } catch (java.net.URISyntaxException ignored) {
                        // An invalid description URL is not a usable renderer advertisement.
                    }
                }
            }
        } finally {
            multicast.release();
        }
        Map<URI, Renderer> renderers = new LinkedHashMap<>();
        int failed = 0;
        for (Map.Entry<URI, InetAddress> entry : locations.entrySet()) {
            try {
                Renderer renderer = describe(wifi, entry.getKey(), entry.getValue());
                if (renderer != null) renderers.put(renderer.control, renderer);
            } catch (IOException | org.xmlpull.v1.XmlPullParserException ignored) {
                failed++;
            }
        }
        if (renderers.isEmpty() && failed > 0) {
            throw new IOException("No usable AVTransport renderer. " + failed + " device description(s) failed.");
        }
        return new ArrayList<>(renderers.values());
    }

    static void putLiveTarget(Intent intent, Renderer target) {
        intent.putExtra("rendererIp", target.ip.getHostAddress());
        intent.putExtra("rendererControl", target.control.toString());
        intent.putExtra("rendererName", target.name);
        intent.putExtra("rendererService", target.service);
        intent.putExtra("wifiAddress", target.wifi.address.getHostAddress());
    }

    static Renderer liveTarget(Context context, Intent intent) throws Exception {
        Wifi wifi = wifi(context);
        String address = intent.getStringExtra("rendererIp");
        if (address == null || !address.matches("[0-9]+(\\.[0-9]+){3}")
                || !wifi.address.getHostAddress().equals(intent.getStringExtra("wifiAddress"))) {
            throw new IOException("Wi-Fi changed. Find renderers again.");
        }
        InetAddress ip = InetAddress.getByName(address);
        URI control = new URI(intent.getStringExtra("rendererControl"));
        String service = intent.getStringExtra("rendererService");
        if (!wifi.contains(ip) || !localHttp(control, ip) || service == null
                || !service.startsWith(TRANSPORT) || !service.substring(TRANSPORT.length()).matches("[1-9][0-9]{0,2}")) {
            throw new IOException("Renderer no longer matches the home Wi-Fi. Find renderers again.");
        }
        return new Renderer(wifi, ip, control, intent.getStringExtra("rendererName"), service);
    }

    private static boolean localHttp(URI uri, InetAddress sender) {
        return "http".equalsIgnoreCase(uri.getScheme()) && sender.getHostAddress().equals(uri.getHost())
                && uri.getUserInfo() == null && uri.getFragment() == null
                && (uri.getPort() == -1 || (uri.getPort() > 0 && uri.getPort() <= 65535));
    }

    private static Renderer describe(Wifi wifi, URI description, InetAddress sender)
            throws IOException, org.xmlpull.v1.XmlPullParserException {
        return parseDescription(wifi, description, sender, request(wifi, description, null, null));
    }

    static Renderer parseDescription(Wifi wifi, URI description, InetAddress sender, byte[] document)
            throws IOException, org.xmlpull.v1.XmlPullParserException {
        XmlPullParser parser = parser(document);
        java.util.ArrayDeque<DeviceServices> stack = new java.util.ArrayDeque<>();
        List<DeviceServices> devices = new ArrayList<>();
        URI base = description;
        for (int token = parser.next(); token != XmlPullParser.END_DOCUMENT; token = parser.next()) {
            if (token == XmlPullParser.START_TAG) {
                switch (parser.getName()) {
                    case "URLBase":
                        URI declared = resolve(description, parser.nextText().trim());
                        if (declared != null && localHttp(declared, sender)) base = declared;
                        break;
                    case "device":
                        DeviceServices device = new DeviceServices();
                        stack.push(device);
                        devices.add(device);
                        break;
                    case "friendlyName":
                        if (!stack.isEmpty()) stack.peek().name = parser.nextText().trim();
                        break;
                    case "service":
                        if (!stack.isEmpty()) readService(parser, stack.peek());
                        break;
                    default:
                        break;
                }
            } else if (token == XmlPullParser.END_TAG && "device".equals(parser.getName()) && !stack.isEmpty()) {
                stack.pop();
            }
        }
        for (DeviceServices device : devices) {
            URI control = sameHost(base, device.transportPath, sender);
            if (control == null) continue;
            URI volume = sameHost(base, device.volumePath, sender);
            URI scpd = sameHost(base, device.volumeScpd, sender);
            RenderingVolume.Endpoint endpoint = volume == null || scpd == null || !isService(device.volumeType, RENDERING)
                    ? null : new RenderingVolume.Endpoint(device.volumeType, volume, scpd);
            String volumeIssue = null;
            if (endpoint == null) {
                if (device.volumeType == null) volumeIssue = "未公布 RenderingControl";
                else if (!isService(device.volumeType, RENDERING)) volumeIssue = "RenderingControl 版本无效";
                else if (volume == null) volumeIssue = "RenderingControl 控制地址缺失或不属于该音箱";
                else volumeIssue = "RenderingControl SCPD 地址缺失或不属于该音箱";
            }
            String name = device.name == null || device.name.isEmpty() ? "Renderer" : device.name;
            return new Renderer(wifi, sender, control, name, device.transportType, endpoint, volumeIssue);
        }
        return null;
    }

    private static void readService(XmlPullParser parser, DeviceServices device)
            throws IOException, org.xmlpull.v1.XmlPullParserException {
        int depth = parser.getDepth();
        String type = null;
        String control = null;
        String scpd = null;
        for (int token = parser.next(); token != XmlPullParser.END_DOCUMENT; token = parser.next()) {
            if (token == XmlPullParser.END_TAG && parser.getDepth() == depth) break;
            if (token != XmlPullParser.START_TAG || parser.getDepth() != depth + 1) continue;
            switch (parser.getName()) {
                case "serviceType":
                    type = parser.nextText().trim();
                    break;
                case "controlURL":
                    control = parser.nextText().trim();
                    break;
                case "SCPDURL":
                    scpd = parser.nextText().trim();
                    break;
                default:
                    break;
            }
        }
        if (isService(type, TRANSPORT) && device.transportPath == null) {
            device.transportType = type;
            device.transportPath = control;
        } else if (type != null && type.startsWith(RENDERING) && device.volumeType == null) {
            device.volumeType = type;
            device.volumePath = control;
            device.volumeScpd = scpd;
        }
    }

    private static boolean isService(String type, String prefix) {
        return type != null && type.startsWith(prefix) && type.substring(prefix.length()).matches("[1-9][0-9]{0,2}");
    }

    private static URI sameHost(URI base, String path, InetAddress sender) {
        if (path == null || path.isEmpty()) return null;
        URI endpoint = resolve(base, path);
        return endpoint != null && localHttp(endpoint, sender) ? endpoint : null;
    }

    private static final class DeviceServices {
        String name;
        String transportType;
        String transportPath;
        String volumeType;
        String volumePath;
        String volumeScpd;
    }

    static XmlPullParser parser(byte[] xml) throws org.xmlpull.v1.XmlPullParserException {
        XmlPullParser parser = Xml.newPullParser();
        if (parser.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        }
        parser.setInput(new java.io.ByteArrayInputStream(xml), null);
        return parser;
    }

    private static URI resolve(URI base, String value) {
        try {
            return base.resolve(value);
        } catch (IllegalArgumentException badUri) {
            return null;
        }
    }

    static void setUri(Renderer renderer, String url, String title, String mime) throws IOException {
        String metadata = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
                + " xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">"
                + "<item id=\"0\" parentID=\"-1\" restricted=\"1\"><dc:title>" + xml(title)
                + "</dc:title><upnp:class>object.item.audioItem.musicTrack</upnp:class>"
                + "<res protocolInfo=\"http-get:*:" + mime + ":*\">" + xml(url) + "</res></item></DIDL-Lite>";
        soap(renderer, "SetAVTransportURI", "<CurrentURI>" + xml(url) + "</CurrentURI><CurrentURIMetaData>"
                + xml(metadata) + "</CurrentURIMetaData>");
    }

    static void play(Renderer renderer) throws IOException {
        soap(renderer, "Play", "<Speed>1</Speed>");
    }

    static void stop(Renderer renderer) throws IOException {
        soap(renderer, "Stop", "");
    }

    private static void soap(Renderer renderer, String action, String fields) throws IOException {
        request(renderer.wifi, renderer.control, soapAction(renderer.service, action),
                soapBody(renderer.service, action, fields), false);
    }

    static String soapAction(String service, String action) {
        return "\"" + service + "#" + action + "\"";
    }

    static String soapBody(String service, String action, String fields) {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\""
                + " s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>"
                + "<u:" + action + " xmlns:u=\"" + service + "\"><InstanceID>0</InstanceID>"
                + fields + "</u:" + action + "></s:Body></s:Envelope>";
    }

    static byte[] request(Wifi wifi, URI uri, String action, String body) throws IOException {
        return request(wifi, uri, action, body, action == null);
    }

    private static byte[] request(Wifi wifi, URI uri, String action, String body, boolean readBody) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) wifi.network.openConnection(uri.toURL(), java.net.Proxy.NO_PROXY);
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(1600);
        conn.setReadTimeout(2000);
        try {
            if (action != null) {
                byte[] payload = body.getBytes(StandardCharsets.UTF_8);
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
                conn.setRequestProperty("SOAPACTION", action);
                conn.setFixedLengthStreamingMode(payload.length);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(payload);
                }
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                byte[] fault = new byte[0];
                if (action != null && conn.getErrorStream() != null) {
                    try (InputStream stream = conn.getErrorStream()) {
                        fault = readBounded(stream, 8192);
                    } catch (IOException ignored) {
                        // Retain the HTTP status when the renderer's fault body is unavailable.
                    }
                }
                throw httpFailure(code, fault);
            }
            if (!readBody) return new byte[0];
            try (InputStream stream = conn.getInputStream()) {
                return readBounded(stream, 128 * 1024);
            }
        } finally {
            conn.disconnect();
        }
    }

    static IOException httpFailure(int code, byte[] body) {
        String fault = new String(body, StandardCharsets.UTF_8);
        java.util.regex.Matcher error = java.util.regex.Pattern
                .compile("<(?:[A-Za-z]+:)?errorCode>\\s*([0-9]+)\\s*</").matcher(fault);
        return new IOException("HTTP " + code + (error.find() ? ", UPnP error " + error.group(1) : ""));
    }

    static byte[] readBounded(InputStream stream, int max) throws IOException {
        ByteArrayOutputStream contents = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = stream.read(buffer)) != -1) {
            if (contents.size() + count > max) throw new IOException("Response too large");
            contents.write(buffer, 0, count);
        }
        return contents.toByteArray();
    }

    private static String xml(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
