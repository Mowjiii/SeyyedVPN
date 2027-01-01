import com.seyyedvpn.client.core.XrayConfigBuilder;
import com.seyyedvpn.client.core.V2RayLinkParser;
import com.seyyedvpn.client.core.AetherBridgeHelper;
import com.seyyedvpn.client.ui.ServerPickerQuery;
import com.seyyedvpn.client.ui.IpLabel;
import com.seyyedvpn.client.model.*;
import org.json.*;
import java.util.List;

// Run with assertions enabled and app classes, kotlin-stdlib and org.json on the JVM classpath.
class ConnectionCheck {
    public static void main(String[] args) {
        var route = new com.seyyedvpn.client.model.ServerProfile();
        route.setSecurity("reality");
        assert route.getRouteLabel().equals("Reality");
        route.setHostHeader("edge.Fastly.net");
        assert route.getRouteLabel().equals("Fastly");
        for(int port : new int[]{22,25556}) {
            route.setPort(port);
            assert route.getRouteLabel().equals("Cdn");
        }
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
        for (String label : List.of("[1.5X] 🇮🇷🇫🇮 Finland1", "🇮🇷 Finland1 | 1.5×")) {
            var relay = V2RayLinkParser.INSTANCE.parseInput("vless://00000000-0000-4000-8000-000000000001@ir.example.org:443#"+label,"demo","test").getProfiles().get(0);
            assert relay.getCountryCode().equals("FI");
            assert relay.getTrafficMultiplier()==1.5;
        }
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
        assert picker.results(profiles,"fa").equals(List.of(p));
        picker.selectFamily("aether");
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
        assert picker.results(profiles,"fa").equals(links);
        links.get(0).setFavorite(true);
        links.get(1).setTrafficMultiplier(0.7);
        picker.toggleFilter("fav");
        assert picker.results(profiles,"fa").equals(List.of(links.get(0)));
        picker.toggleFilter("low_mult");
        assert picker.results(profiles,"fa").equals(List.of(links.get(1)));
        picker.toggleFilter("low_mult");
        assert picker.results(profiles,"fa").equals(links);
        picker.setProtocol("aether");
        assert picker.results(profiles,"fa").equals(links);
        picker.clearFilters();
        assert picker.results(profiles,"fa").equals(links);
        picker.selectFamily("xray");
        assert picker.results(profiles,"en").equals(List.of(p));
        System.out.println("Ather import, aliases, transports, isolated tabs and filters passed");
        var bridge = AetherBridgeHelper.INSTANCE;
        var original = bridge.parseUri("aether://192.0.2.1:8443?protocol=masque&transport=h3&psiphon=chain&region=NL");
        var plan = bridge.transportAttempts(original);
        assert plan.size() == 2 && plan.get(0) == original;
        assert original.getTransport().equals("h3") && original.getEndpointPort() == 8443;
        var retry = plan.get(1);
        assert retry.getTransport().equals("h2") && retry.getEndpointPort() == 443;
        assert retry.getRegion().equals("NL") && retry.getPsiphon().equals("chain");
        var argsH2 = bridge.buildCliArguments(retry,10820,10831,10832,null);
        assert argsH2.contains("--h2") && !argsH2.contains("--h3") && argsH2.contains("--psiphon");
        assert argsH2.contains("192.0.2.1:443");
        assert bridge.transportAttempts(retry).size() == 1;
        for (String opts : List.of("transport=h2", "protocol=wg", "psiphon=only", "tor=only", "psiphon=reverse")) {
            assert bridge.transportAttempts(bridge.parseUri("aether://192.0.2.1:443?"+opts)).size() == 1;
        }
        assert bridge.transportAttempts(bridge.parseUri("aether://192.0.2.1:9443?transport=h3")).get(1).getEndpointPort() == 9443;
        System.out.println("Aether single HTTP/2 retry and profile preservation passed");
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
