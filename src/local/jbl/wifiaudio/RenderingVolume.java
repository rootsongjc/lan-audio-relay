package local.jbl.wifiaudio;

import org.xmlpull.v1.XmlPullParser;
import java.io.IOException;
import java.io.EOFException;
import java.net.URI;

final class RenderingVolume {
    private static final String MASTER = "<Channel>Master</Channel>";

    static final class Endpoint {
        final String type;
        final URI control;
        final URI scpd;

        Endpoint(String type, URI control, URI scpd) {
            this.type = type;
            this.control = control;
            this.scpd = scpd;
        }
    }

    static final class Failure extends IOException {
        private static final long serialVersionUID = 1L;
        final Integer confirmedVolume;

        Failure(String stage, Exception cause) {
            super(stage + " · " + cause.getMessage(), cause);
            confirmedVolume = null;
        }

        Failure(String message) { this(message, (Integer) null); }

        Failure(String message, Integer confirmedVolume) {
            super(message);
            this.confirmedVolume = confirmedVolume;
        }
    }

    static final class Capability {
        final boolean get;
        final boolean set;
        final VolumeSlider.Range range;
        final String issue;

        Capability(boolean get, boolean set, boolean master, int minimum, int maximum, int step) {
            this.get = get && master;
            VolumeSlider.Range grid = VolumeSlider.Range.verified(minimum, maximum, step);
            this.set = set && this.get && grid != null;
            this.range = this.set ? grid : null;
            if (!get) issue = "未公布 GetVolume";
            else if (!master) issue = "未公布 Master 主声道";
            else if (!set) issue = "未公布 SetVolume";
            else if (grid == null) issue = "Volume 范围或步长无效";
            else issue = null;
        }
    }

    static Capability readCapability(Dlna.Renderer renderer) throws Failure {
        byte[] document;
        try {
            document = Dlna.request(renderer.wifi, renderer.volume.scpd, null, null);
        } catch (Exception error) {
            throw new Failure("SCPD 读取失败", error);
        }
        try {
            return parseCapability(document);
        } catch (Exception error) {
            throw new Failure("SCPD 内容无效", error);
        }
    }

    static int readCurrent(Dlna.Renderer renderer) throws Failure {
        try {
            return get(renderer);
        } catch (Exception error) {
            throw new Failure("GetVolume 读取失败", error);
        }
    }

    static int setTarget(Dlna.Renderer renderer, Capability capability, int expected, int next) throws Failure {
        if (capability.range == null || !capability.range.canSet(next) || !capability.range.contains(expected)) {
            throw new Failure("音量范围未确认，请刷新");
        }
        int current = readCurrent(renderer);
        if (current == next) return current;
        if (current != expected) throw new Failure("音箱音量已变化（当前 " + current + "），请刷新后重试", current);
        try {
            set(renderer, next);
        } catch (Exception error) {
            throw new Failure("SetVolume 写入未确认", error);
        }
        int confirmed;
        try {
            confirmed = readback(renderer);
        } catch (Exception error) {
            throw new Failure("SetVolume 已获响应（请求 " + next + "），GetVolume 回读失败", error);
        }
        if (confirmed != next) {
            throw new Failure("SetVolume 回读不一致：请求 " + next + "，音箱返回 " + confirmed, confirmed);
        }
        return confirmed;
    }

    private static int readback(Dlna.Renderer renderer) throws Exception {
        try {
            return get(renderer);
        } catch (EOFException first) {
            try {
                return get(renderer);
            } catch (Exception retry) {
                Failure error = new Failure("连接提前关闭，已重试一次只读回读", retry);
                error.addSuppressed(first);
                throw error;
            }
        }
    }

    static Capability parseCapability(byte[] document) throws Exception {
        XmlPullParser parser = Dlna.parser(document);
        if (parser.nextTag() != XmlPullParser.START_TAG || !"scpd".equals(parser.getName())) {
            throw new IOException("根元素不是 scpd");
        }
        boolean get = false;
        boolean set = false;
        boolean master = true;
        int minimum = -1;
        int maximum = -1;
        int step = 1;
        for (int token = parser.next(); token != XmlPullParser.END_DOCUMENT; token = parser.next()) {
            if (token != XmlPullParser.START_TAG) continue;
            if ("action".equals(parser.getName())) {
                int depth = parser.getDepth();
                for (int part = parser.next(); part != XmlPullParser.END_DOCUMENT; part = parser.next()) {
                    if (part == XmlPullParser.END_TAG && parser.getDepth() == depth) break;
                    if (part != XmlPullParser.START_TAG || parser.getDepth() != depth + 1
                            || !"name".equals(parser.getName())) continue;
                    String name = parser.nextText().trim();
                    get |= "GetVolume".equals(name);
                    set |= "SetVolume".equals(name);
                }
            } else if ("stateVariable".equals(parser.getName())) {
                StateVariable variable = readVariable(parser);
                if ("Volume".equals(variable.name)) {
                    minimum = variable.minimum;
                    maximum = variable.maximum;
                    step = variable.step;
                } else if ("A_ARG_TYPE_Channel".equals(variable.name) && variable.hasChannels) {
                    master = variable.master;
                }
            }
        }
        return new Capability(get, set, master, minimum, maximum, step);
    }

    private static StateVariable readVariable(XmlPullParser parser) throws Exception {
        StateVariable variable = new StateVariable();
        int depth = parser.getDepth();
        for (int token = parser.next(); token != XmlPullParser.END_DOCUMENT; token = parser.next()) {
            if (token == XmlPullParser.END_TAG && parser.getDepth() == depth) break;
            if (token != XmlPullParser.START_TAG) continue;
            switch (parser.getName()) {
                case "name": variable.name = parser.nextText().trim(); break;
                case "minimum": variable.minimum = value(parser.nextText()); break;
                case "maximum": variable.maximum = value(parser.nextText()); break;
                case "step": variable.step = value(parser.nextText()); break;
                case "allowedValue":
                    variable.hasChannels = true;
                    variable.master |= "Master".equals(parser.nextText().trim());
                    break;
                default: break;
            }
        }
        return variable;
    }

    private static final class StateVariable {
        String name;
        int minimum = -1;
        int maximum = -1;
        int step = 1;
        boolean hasChannels;
        boolean master;
    }

    static int get(Dlna.Renderer renderer) throws Exception {
        return parseResponse(soap(renderer, "GetVolume", MASTER), "GetVolumeResponse");
    }

    static void set(Dlna.Renderer renderer, int volume) throws Exception {
        if (volume < 0 || volume > 65535) throw new IOException("Invalid volume");
        parseResponse(soap(renderer, "SetVolume", MASTER + "<DesiredVolume>" + volume + "</DesiredVolume>"),
                "SetVolumeResponse");
    }

    private static byte[] soap(Dlna.Renderer renderer, String action, String fields) throws IOException {
        Endpoint endpoint = renderer.volume;
        return RenderingHttp.post(renderer.wifi, endpoint.control, Dlna.soapAction(endpoint.type, action),
                Dlna.soapBody(endpoint.type, action, fields));
    }

    static int parseResponse(byte[] document, String expected) throws Exception {
        XmlPullParser parser = Dlna.parser(document);
        for (int token = parser.next(); token != XmlPullParser.END_DOCUMENT; token = parser.next()) {
            if (token != XmlPullParser.START_TAG) continue;
            if ("Fault".equals(parser.getName())) throw new IOException("收到 SOAP Fault");
            if (!expected.equals(parser.getName())) continue;
            if ("SetVolumeResponse".equals(expected)) return 0;
            int depth = parser.getDepth();
            for (int field = parser.next(); field != XmlPullParser.END_DOCUMENT; field = parser.next()) {
                if (field == XmlPullParser.END_TAG && parser.getDepth() == depth) break;
                if (field != XmlPullParser.START_TAG || parser.getDepth() != depth + 1
                        || !"CurrentVolume".equals(parser.getName())) continue;
                int volume = value(parser.nextText());
                if (volume >= 0) return volume;
                break;
            }
        }
        throw new IOException("Invalid RenderingControl response");
    }

    private static int value(String text) {
        try {
            int value = Integer.parseInt(text.trim());
            return value >= 0 && value <= 65535 ? value : -1;
        } catch (NumberFormatException error) {
            return -1;
        }
    }
}
