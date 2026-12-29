import in.dragonbra.javasteam.networking.steam3.ProtocolTypes;
import in.dragonbra.javasteam.steam.discovery.ServerRecord;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration;
import in.dragonbra.javasteam.util.log.DefaultLogListener;
import in.dragonbra.javasteam.util.log.LogManager;

import java.net.InetSocketAddress;
import java.security.Security;
import java.util.Map;

/** How long the Steam library itself takes to connect to a given server, again and again. */
public class Lines {
    static volatile String said;

    public static void main(String[] a) throws Exception {
        Security.removeProvider("BC");
        Security.addProvider(new org.bouncycastle.jce.provider.BouncyCastleProvider());
        LogManager.addListener(new DefaultLogListener());
        int times = Integer.parseInt(a[0]);
        for (int s = 1; s < a.length; s++) {
            StringBuilder all = new StringBuilder();
            for (int i = 0; i < times; i++) {
                SteamClient c = new SteamClient(SteamConfiguration.create(b -> { }));
                CallbackManager m = new CallbackManager(c);
                said = null;
                m.subscribe(ConnectedCallback.class, x -> said = "up");
                m.subscribe(DisconnectedCallback.class, x -> { if (said == null) said = "down"; });
                long from = System.nanoTime();
                System.out.println("== " + System.currentTimeMillis() / 1000.0 + " " + a[s] + " " + i);
                c.connect(new ServerRecord(InetSocketAddress.createUnresolved(a[s] + ".steamserver.net", 443), ProtocolTypes.WEB_SOCKET));
                boolean dumped = false;
                while (said == null && System.nanoTime() - from < 40_000_000_000L) {
                    m.runWaitCallbacks(50L);
                    if (!dumped && System.nanoTime() - from > 6_000_000_000L) {
                        dumped = true;
                        for (Map.Entry<Thread, StackTraceElement[]> t : Thread.getAllStackTraces().entrySet()) {
                            if (t.getValue().length == 0) continue;
                            System.out.println("-- " + t.getKey().getName() + " " + t.getKey().getState());
                            for (StackTraceElement e : t.getValue()) System.out.println("     " + e);
                        }
                    }
                }
                long ms = (System.nanoTime() - from) / 1_000_000;
                all.append(' ').append(ms).append("up".equals(said) ? "" : String.valueOf(said));
                c.disconnect();
                Thread.sleep(300);
            }
            System.out.println("TIMES " + a[s] + ":" + all);
        }
        System.exit(0);
    }
}
