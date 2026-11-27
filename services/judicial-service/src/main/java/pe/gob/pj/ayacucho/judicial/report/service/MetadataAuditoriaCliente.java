package pe.gob.pj.ayacucho.judicial.report.service;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Privacy-minimized metadata derived only from the servlet peer address and bounded User-Agent header. */
public final class MetadataAuditoriaCliente {
    private static final Pattern IPV4 = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
    private static final Pattern BROWSER = Pattern.compile("(Edg|Chrome|Firefox|Version)/(\\d{1,3})");

    private MetadataAuditoriaCliente() { }

    /** Uses request.getRemoteAddr(); forwarded headers are deliberately not consulted. */
    public static String ipEnmascarada(String remoteAddress) {
        if (remoteAddress == null || remoteAddress.length() > 64 || remoteAddress.indexOf('%') >= 0) return null;
        Matcher ipv4 = IPV4.matcher(remoteAddress);
        if (ipv4.matches()) {
            int[] octets = new int[4];
            for (int i = 0; i < 4; i++) {
                try { octets[i] = Integer.parseInt(ipv4.group(i + 1)); }
                catch (NumberFormatException invalid) { return null; }
                if (octets[i] > 255) return null;
            }
            return octets[0] + "." + octets[1] + "." + octets[2] + ".0/24";
        }
        if (!remoteAddress.contains(":")) return null;
        try {
            byte[] address = InetAddress.getByName(remoteAddress).getAddress();
            if (address.length != 16) return null;
            for (int i = 6; i < address.length; i++) address[i] = 0;
            return InetAddress.getByAddress(address).getHostAddress() + "/48";
        } catch (UnknownHostException invalid) {
            return null;
        }
    }

    /** Stores only a browser family and major version; never persists the raw identifying header. */
    public static String userAgentReducido(String rawUserAgent) {
        if (rawUserAgent == null || rawUserAgent.length() > 512
                || rawUserAgent.chars().anyMatch(Character::isISOControl)) return null;
        Matcher matcher = BROWSER.matcher(rawUserAgent);
        String family = null;
        String major = null;
        while (matcher.find()) {
            String token = matcher.group(1);
            if ("Edg".equals(token)) { family = "Edge"; major = matcher.group(2); break; }
            if ("Chrome".equals(token)) { family = "Chrome"; major = matcher.group(2); }
            if ("Firefox".equals(token)) { family = "Firefox"; major = matcher.group(2); }
            if ("Version".equals(token) && rawUserAgent.contains("Safari")) {
                family = "Safari"; major = matcher.group(2);
            }
        }
        return family == null ? "Otro" : family + "/" + major;
    }
}
