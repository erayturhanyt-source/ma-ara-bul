package com.magarabul;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.Direction;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;

public class MagaraBul implements ClientModInitializer {
    private static final int STEP = 2;          // her 2 blokta bir örnek
    private static final int MIN_BLOKS = 4000;  // "büyük mağara" sınırı

    private static final class Cave {
        final int size;
        final BlockPos pos;
        int diamonds;
        BlockPos diamondPos;
        Cave(int size, BlockPos pos) { this.size = size; this.pos = pos; }
    }

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, ctx) -> {
            for (String name : new String[] {"magara", "elmas"}) {
                boolean diamond = name.equals("elmas");
                dispatcher.register(ClientCommands.literal(name)
                    .executes(c -> scan(c.getSource(), 6, diamond))
                    .then(ClientCommands.argument("chunk", IntegerArgumentType.integer(1, 10))
                        .executes(c -> scan(c.getSource(), IntegerArgumentType.getInteger(c, "chunk"), diamond))));
            }
        });
    }

    private static int scan(FabricClientCommandSource source, int radius, boolean diamond) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) return 0;

        BlockPos me = mc.player.blockPosition();
        int x0 = ((me.getX() >> 4) - radius) << 4;
        int z0 = ((me.getZ() >> 4) - radius) << 4;
        int y0 = level.getMinY();
        int w = (radius * 2 + 1) * 16 / STEP;
        int h = (200 - y0) / STEP;

        BitSet air = new BitSet(w * w * h);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();

        for (int i = 0; i < w; i++) {
            for (int k = 0; k < w; k++) {
                int x = x0 + i * STEP, z = z0 + k * STEP;
                if (!level.getChunkSource().hasChunk(x >> 4, z >> 4)) continue;
                // yüzeyin 10 blok altına kadar bak, gökyüzü mağara sayılmasın
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 10;
                for (int j = 0; j < h && y0 + j * STEP < top; j++) {
                    if (level.getBlockState(p.set(x, y0 + j * STEP, z)).isAir()) {
                        air.set((j * w + k) * w + i);
                    }
                }
            }
        }

        List<Cave> caves = new ArrayList<>();
        HashMap<Integer, Cave> cells = new HashMap<>(); // hava noktası -> mağara
        int[] queue = new int[1024];
        for (int start = air.nextSetBit(0); start >= 0; start = air.nextSetBit(start + 1)) {
            int head = 0, tail = 0;
            queue[tail++] = start;
            air.clear(start);
            long sx = 0, sy = 0, sz = 0;

            while (head < tail) {
                int n = queue[head++];
                int i = n % w, k = (n / w) % w, j = n / (w * w);
                sx += i; sy += j; sz += k;
                int[] next = {
                    i > 0 ? n - 1 : -1, i < w - 1 ? n + 1 : -1,
                    k > 0 ? n - w : -1, k < w - 1 ? n + w : -1,
                    j > 0 ? n - w * w : -1, j < h - 1 ? n + w * w : -1
                };
                for (int m : next) {
                    if (m >= 0 && air.get(m)) {
                        air.clear(m);
                        if (tail == queue.length) queue = Arrays.copyOf(queue, tail * 2);
                        queue[tail++] = m;
                    }
                }
            }

            int size = tail * STEP * STEP * STEP;
            if (size < MIN_BLOKS) continue;

            // merkeze en yakın gerçek hava noktasını seç
            double cx = (double) sx / tail, cy = (double) sy / tail, cz = (double) sz / tail;
            double best = Double.MAX_VALUE;
            BlockPos point = me;
            for (int q = 0; q < tail; q++) {
                int n = queue[q];
                int i = n % w, k = (n / w) % w, j = n / (w * w);
                double d = (i - cx) * (i - cx) + (j - cy) * (j - cy) + (k - cz) * (k - cz);
                if (d < best) {
                    best = d;
                    point = new BlockPos(x0 + i * STEP, y0 + j * STEP, z0 + k * STEP);
                }
            }
            Cave cave = new Cave(size, point);
            caves.add(cave);
            if (diamond) {
                for (int q = 0; q < tail; q++) cells.put(queue[q], cave);
            }
        }

        if (diamond) {
            findDiamonds(level, cells, x0, y0, z0, w, h);
            caves.removeIf(c -> c.diamonds == 0);
        }

        if (caves.isEmpty()) {
            source.sendFeedback(Component.literal(diamond ? "Yakında elmaslı büyük mağara yok. Biraz ilerleyip tekrar dene."
                        : "Yakında büyük mağara yok. Biraz ilerleyip tekrar dene."));
            return 0;
        }

        caves.sort(Comparator.<Cave>comparingInt(c -> diamond ? c.diamonds : c.size).reversed());
        source.sendFeedback(Component.literal(diamond ? "§bElmaslı mağaralar (koordinat elmasın yeri):" : "§aBulunan büyük mağaralar:"));
        for (int n = 0; n < Math.min(5, caves.size()); n++) {
            Cave c = caves.get(n);
            BlockPos t = diamond ? c.diamondPos : c.pos;
            int dx = t.getX() - me.getX();
            int dz = t.getZ() - me.getZ();
            String dir = (dz < 0 ? "kuzey " : "güney ") + Math.abs(dz) + ", "
                       + (dx > 0 ? "doğu " : "batı ") + Math.abs(dx);
            source.sendFeedback(Component.literal(
                (n + 1) + ") §eX " + t.getX() + " Y " + t.getY() + " Z " + t.getZ()
                + "§r  ~" + c.size + " blok" + (diamond ? ", §b" + c.diamonds + " elmas§r" : "") + "  (" + dir + ")"));
        }
        return 1;
    }

    // mağara duvarında açıkta duran elmasları say (elmas sadece Y 16 altında çıkar)
    private static void findDiamonds(ClientLevel level, HashMap<Integer, Cave> cells,
                                     int x0, int y0, int z0, int w, int h) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = x0; x < x0 + w * STEP; x++) {
            for (int z = z0; z < z0 + w * STEP; z++) {
                if (!level.getChunkSource().hasChunk(x >> 4, z >> 4)) continue;
                for (int y = y0; y <= 16; y++) {
                    BlockState state = level.getBlockState(p.set(x, y, z));
                    if (!state.is(Blocks.DIAMOND_ORE) && !state.is(Blocks.DEEPSLATE_DIAMOND_ORE)) continue;

                    BlockPos ore = p.immutable();
                    for (Direction d : Direction.values()) {
                        BlockPos side = ore.relative(d);
                        if (!level.getBlockState(side).isAir()) continue;
                        Cave cave = nearCave(cells, side, x0, y0, z0, w, h);
                        if (cave != null) {
                            cave.diamonds++;
                            cave.diamondPos = ore;
                            break;
                        }
                    }
                }
            }
        }
    }

    private static Cave nearCave(HashMap<Integer, Cave> cells, BlockPos pos,
                                 int x0, int y0, int z0, int w, int h) {
        int i = (pos.getX() - x0) / STEP, j = (pos.getY() - y0) / STEP, k = (pos.getZ() - z0) / STEP;
        for (int a = i - 1; a <= i + 1; a++)
            for (int b = j - 1; b <= j + 1; b++)
                for (int c = k - 1; c <= k + 1; c++) {
                    if (a < 0 || b < 0 || c < 0 || a >= w || b >= h || c >= w) continue;
                    Cave cave = cells.get((b * w + c) * w + a);
                    if (cave != null) return cave;
                }
        return null;
    }
}
