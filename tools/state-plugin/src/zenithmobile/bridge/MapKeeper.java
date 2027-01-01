package zenithmobile.bridge;

import com.zenith.Globals;
import com.zenith.cache.data.map.StoredMapData;
import com.zenith.network.client.ClientSession;
import com.zenith.network.codec.ClientEventLoopPacketHandler;
import com.zenith.network.codec.PacketCodecRegistries;
import com.zenith.network.codec.PacketHandlerCodec;
import com.zenith.network.codec.PacketHandlerStateCodec;
import org.geysermc.mcprotocollib.protocol.data.ProtocolState;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.ClientboundRespawnPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.level.ClientboundMapItemDataPacket;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 修「手里的地图画有时是空白」。
 *
 * 服务器对每张地图只发一次完整画面，之后只发变化；玩家退出游戏再连回代理时，
 * 画面全靠代理缓存补发。代理的缓存有三个漏洞：
 *  1. 换维度（进出地狱门等）时把地图一起清空。服务器认为我们已经有图，不会重发，
 *     之后再连回代理就是空白。原版客户端换维度是保留地图的，这里照做。
 *  2. 最多约 128 张，满了之后新见到的图直接不存。看过地图画墙就很容易满。
 *  3. 服务器有时只发标记、不带画面。代理没见过这张图时会当成一张全黑的图存下来：
 *     导出是黑的，玩家重新连入时还会拿黑图盖掉正常画面。没有画面就不该存。
 *
 * 换服务器（LOGIN / 重新进入配置阶段）和断线时照旧清空：不同服务器的地图编号会重复。
 */
final class MapKeeper {

    private static final int DEFAULT_LIMIT = 128;
    /** 一张 16 KB，512 张约 8 MB。再大的话小内存账号连入时会吃紧 */
    private static final int LIMIT = 512;

    /** 只在代理的客户端事件循环里读写 */
    private static Map<Integer, StoredMapData> saved = Map.of();

    /** 当前这个包是不是「没见过的图，又不带画面」 */
    private static boolean blank;
    /** 提示过的编号，同一张图不重复打日志 */
    private static final Set<Integer> reported = new HashSet<>();

    private MapKeeper() {}

    static void install() {
        // 用户自己改过上限就不动
        var cache = Globals.CONFIG.debug.server.cache;
        if (cache.maxCachedMaps == DEFAULT_LIMIT) cache.maxCachedMaps = LIMIT;

        // 代理自己的处理器优先级是 0，数字大的先执行：先存一份 → 代理清空 → 放回去。
        // 三步都排在同一个事件循环里，中间不会插进别的包。
        ClientEventLoopPacketHandler<ClientboundRespawnPacket, ClientSession> before = (packet, session) -> {
            saved = Map.copyOf(Globals.CACHE.getMapDataCache().getMapDataMap());
            return true;
        };
        ClientEventLoopPacketHandler<ClientboundRespawnPacket, ClientSession> after = (packet, session) -> {
            saved.forEach(Globals.CACHE.getMapDataCache().getMapDataMap()::putIfAbsent);
            saved = Map.of();
            return true;
        };
        ClientEventLoopPacketHandler<ClientboundMapItemDataPacket, ClientSession> check = (packet, session) -> {
            blank = packet.getData() == null
                && !Globals.CACHE.getMapDataCache().getMapDataMap().containsKey(packet.getMapId());
            return true;
        };
        ClientEventLoopPacketHandler<ClientboundMapItemDataPacket, ClientSession> drop = (packet, session) -> {
            if (!blank) return true;
            int id = packet.getMapId();
            Globals.CACHE.getMapDataCache().getMapDataMap().remove(id);
            if (reported.size() < 200 && reported.add(id)) {
                System.out.println("[ZenithBridge] 地图 " + id + " 只收到标记、没有画面，先不保存");
            }
            return true;
        };
        register("zenithmobile-map-save", 1000, before, check);
        register("zenithmobile-map-restore", -1000, after, drop);
    }

    private static void register(
        String id, int priority,
        ClientEventLoopPacketHandler<ClientboundRespawnPacket, ClientSession> respawn,
        ClientEventLoopPacketHandler<ClientboundMapItemDataPacket, ClientSession> mapData
    ) {
        PacketCodecRegistries.CLIENT_REGISTRY.register(PacketHandlerCodec.clientBuilder()
            .setId(id)
            .setPriority(priority)
            .state(ProtocolState.GAME, PacketHandlerStateCodec.clientBuilder()
                .inbound(ClientboundRespawnPacket.class, respawn)
                .inbound(ClientboundMapItemDataPacket.class, mapData)
                .build())
            .build());
    }
}
