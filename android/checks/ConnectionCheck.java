import com.seyyedvpn.client.core.XrayConfigBuilder;
import com.seyyedvpn.client.core.V2RayLinkParser;
import com.seyyedvpn.client.ui.ServerPickerQuery;
import com.seyyedvpn.client.ui.IpLabel;
import com.seyyedvpn.client.model.*;
import org.json.*;
import java.util.List;

// Run with assertions enabled and app classes, kotlin-stdlib and org.json on the JVM classpath.
class ConnectionCheck {
    public static void main(String[] args) {
        if (!ConnectionCheck.class.desiredAssertionStatus()) throw new IllegalStateException("Enable -ea");
        var builder = XrayConfigBuilder.INSTANCE;
        var p = new ServerProfile();
        p.setAddress("edge.example.org");
        p.setPort(443);
        p.setNetwork("xhttp");
        p.setSecurity("tls");
        p.setPath("/test");
        var s = new AppSettings();
        var warp = new WarpAccount("dummy","","","172.16.0.2","","dummy","192.0.2.2",443,List.of(0,0,0),true);
        int checks = 0;
        for (String mode : List.of("panel","desktop","custom")) {
            for (int w=0; w<=2; w++) for (int filter=0; filter<3; filter++) {
                s.setWarpMode(w);
                s.setEnforceAdBlock(filter==1);
                s.setEnforceFamilySafe(filter==2);
                s.setDnsMode(mode);
                s.setRemoteDns("https://dns.example.org/dns-query");
                var config = new JSONObject(builder.buildConfig(p,s,true,10808,10809,warp,"192.0.2.1",null,0));
                var dns = config.getJSONObject("dns");
                var servers = dns.getJSONArray("servers").toString().replace("\\/","/");
                assert !servers.contains("tcp://https:");
                assert !dns.getBoolean("enableParallelQuery") && !dns.getBoolean("serveStale");
                assert config.has("fakedns") == (w==0 && filter==0 && mode.equals("panel"));
                if (filter>0) assert servers.contains(filter==1?"94.140.14.14":"1.1.1.3");
                else if (w==0) {
                    if(mode.equals("panel")) assert servers.contains("https://1.1.1.1/dns-query") && servers.contains("https://8.8.8.8/dns-query");
                    if(mode.equals("desktop")) assert servers.contains("doh.pub") && servers.contains("185.222.222.222") && servers.contains("localhost");
                    if(mode.equals("custom")) assert servers.contains("https://dns.example.org/dns-query");
                }
                var rules=config.getJSONObject("routing").getJSONArray("rules");
                for(int i=0;i<rules.length();i++) {
                    var r=rules.getJSONObject(i);
                    assert !(r.optInt("port")==443 && "block".equals(r.optString("outboundTag")));
                }
                var proxy=config.getJSONArray("outbounds").getJSONObject(w==2?1:0);
                assert !proxy.has("mux") && !proxy.getJSONObject("settings").has("multiplex");
                var xh=proxy.getJSONObject("streamSettings").getJSONObject("xhttpSettings");
                assert xh.getJSONObject("xmux").getInt("maxConcurrency")==4;
                assert xh.getString("path").equals("/test");
                checks++;
            }
        }
        p.setNetwork("tcp");
        for(String flow : List.of("","xtls-rprx-vision")) {
            p.setFlow(flow);
            var obj = new JSONObject(builder.buildMinimalTestConfig(p,10809,java.util.Map.of()));
            var out = obj.getJSONArray("outbounds").getJSONObject(0).getJSONObject("settings");
            assert !out.has("vnext");
            assert out.has("multiplex")==flow.isEmpty();
            if(flow.isEmpty()) {
                var mux=out.getJSONObject("multiplex");
                assert mux.getInt("maxInnerConns")==4 && mux.getInt("xudpMaxInnerConns")==4;
                assert mux.getString("xudpProxyUDP443").equals("allow");
            }
            checks++;
        }
        System.out.println(checks+" configuration cases passed");
        var picker = new ServerPickerQuery();
        p.setProtocol("vless");
        p.setName("Feather");
        var links = V2RayLinkParser.INSTANCE.parseInput(
            "aether://192.0.2.1:443?protocol=masque&transport=h2&region=DE#West\n" +
            "aether://192.0.2.2:8443?protocol=wg&transport=h3&region=GB#East", "test", "check"
        ).getProfiles();
        assert links.size() == 2;
        var profiles = List.of(p,links.get(0),links.get(1));
        picker.setSort("default");
        for (String term : List.of("Aether", "ATHER", "آتر", "اتر", "ایتر", "آیتر")) {
            picker.setSearch(term);
            assert picker.requestsAether();
            assert picker.results(profiles,"fa").equals(links);
            assert picker.results(List.of(p),"fa").isEmpty();
        }
        picker.setSearch("ather masque h2");
        assert picker.results(profiles,"en").equals(List.of(links.get(0)));
        picker.setSearch("WG H3");
        assert picker.results(profiles,"en").equals(List.of(links.get(1)));
        picker.clearFilters();
        picker.setProtocol("vless");
        picker.selectTab("aether");
        assert picker.results(profiles,"fa").equals(links);
        assert picker.getActiveTab().equals("aether");
        picker.selectTab("all");
        assert picker.results(profiles,"fa").equals(profiles);
        System.out.println("Aether import, aliases, transports and tab selection passed");
        var sub = new SubscriptionItem();
        var quota = new AccountQuota();
        var balances = SubscriptionBalance.Companion;
        assert balances.external(sub) == null;
        assert balances.account(quota).getFraction() == null;
        sub.setName("example");
        sub.setTotalBytes(100);
        sub.setDownloadBytes(32);
        sub.setUploadBytes(8);
        var left = balances.external(sub);
        assert left.getName().equals("example") && left.getRemaining() == 60 && left.getFraction() == .60f;
        sub.setUploadBytes(Long.MAX_VALUE);
        assert balances.external(sub).getRemaining() == 0;
        quota.setTotalBytes(400);
        quota.setUsedBytes(60);
        assert balances.account(quota).getRemaining() == 340;
        quota.setUsedBytes(500);
        assert balances.account(quota).getFraction() == 0f;
        quota.setUsedBytes(-10);
        assert balances.account(quota).getFraction() == 1f;
        System.out.println("Subscription balance checks passed");
        var ips = IpLabel.INSTANCE;
        for (String value : List.of("192.0.2.10", "2001:db8::1", "::ffff:192.0.2.100")) {
            assert ips.address(" " + value + " ").equals(value);
            assert ips.text(value, false, false, true).equals(value);
            assert !ips.text(value, true, false, false).contains(value);
        }
        for (String value : List.of("---.---.---.---","example.org","999.1.1.1","1.2.3","<html>", ":", "1::2::3", "")) {
            assert ips.address(value).isEmpty();
        }
        assert ips.text("", false, false, false).contains("Retry");
        assert !ips.text("", false, true, true).equals(ips.text("", false, false, true));
        System.out.println("IP label and IPv4/IPv6 parsing checks passed");
    }
}
