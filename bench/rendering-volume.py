#!/usr/bin/env python3
"""Exercise RenderingControl against a loopback renderer with host-side Android shims."""
from pathlib import Path
import os
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
platform = Path(os.environ.get("ANDROID_PLATFORM_JAR", ROOT / ".sdk/android-35/android.jar"))
kxml = Path(sys.argv[1] if len(sys.argv) > 1 else ROOT / ".build/kxml2-2.3.0.jar")
source = ROOT / "src/local/jbl/wifiaudio"

with tempfile.TemporaryDirectory() as directory:
    work = Path(directory)
    xml = work / "Xml.java"
    xml.write_text("""
package android.util;
public final class Xml {
    public static org.xmlpull.v1.XmlPullParser newPullParser() throws org.xmlpull.v1.XmlPullParserException {
        org.xmlpull.v1.XmlPullParser parser = new org.kxml2.io.KXmlParser();
        parser.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
        return parser;
    }
}
""")
    network = work / "Network.java"
    network.write_text("""
package android.net;
public final class Network {
    public java.net.URLConnection openConnection(java.net.URL url, java.net.Proxy proxy) throws java.io.IOException {
        return url.openConnection(proxy);
    }
    public void bindSocket(java.net.DatagramSocket socket) { }
    public javax.net.SocketFactory getSocketFactory() { return javax.net.SocketFactory.getDefault(); }
}
""")
    classpath = os.pathsep.join(map(str, (work, kxml, platform)))
    subprocess.run(["javac", "-cp", classpath, "-d", directory, str(xml), str(network),
                    *(str(source / f"{name}.java") for name in
                      ("Dlna", "RenderingVolume", "RenderingHttp", "ClipServer", "VolumeSlider")),
                    *(str(ROOT / "bench" / f"{name}.java") for name in
                      ("RenderingFixture", "RenderingKeepAliveFixture"))], check=True)
    for fixture in ("RenderingFixture", "RenderingKeepAliveFixture"):
        subprocess.run(["java", "-cp", classpath, f"local.jbl.wifiaudio.{fixture}"], check=True)
