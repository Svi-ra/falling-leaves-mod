package pzmod.fallingleaves.core.deposit;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import pzmod.fallingleaves.core.LeafCore;

/**
 * File format of one cached block of lying leaves (plan §3.10, Stage 7): a header and the block's subcells, Deflate
 * compressed. Big-endian:
 * <pre>
 *   int    MAGIC 'FLDC'
 *   short  LeafCore.FORMAT_VERSION
 *   short  w, h                     subcells
 *   double savedHours               game world age at the save
 *   byte   season                   ErosionSeason at the save (−1 unknown)
 *   float  progress                 its progress 0..1
 *   int    rawLength                bytes after inflating
 *   ...    Deflate(counts as w·h big-endian shorts, w·h wetness bytes, w·h colour bytes)
 * </pre>
 * A file of another version, size or a damaged one throws {@link IOException}: the caller ignores it (one WARN) and
 * generates the block again. Allocates; never part of a simulation step.
 */
public final class DepositCodec {
    public static final int MAGIC = 0x464C4443; // "FLDC"

    /** What the header says about the moment of the save. */
    public static final class Block {
        public final int w;
        public final int h;
        public final char[] counts;
        public final byte[] wets;
        public final byte[] colours;
        public double savedHours;
        public int season = -1;
        public float progress;

        public Block(int w, int h) {
            if (w <= 0 || h <= 0 || w > 4096 || h > 4096) throw new IllegalArgumentException("block " + w + "x" + h);
            this.w = w;
            this.h = h;
            counts = new char[w * h];
            wets = new byte[w * h];
            colours = new byte[w * h];
        }

        public long total() {
            long n = 0;
            for (char c : counts) n += c;
            return n;
        }
    }

    private DepositCodec() {}

    /** Copies the block at {@code (i0, j0)} out of {@code g}. */
    public static Block read(DepositGrid g, int i0, int j0, int w, int h) {
        Block b = new Block(w, h);
        g.readBlock(i0, j0, w, h, b.counts, b.wets, b.colours);
        return b;
    }

    public static byte[] encode(Block b) {
        int n = b.w * b.h;
        byte[] raw = new byte[n * 4];
        for (int k = 0; k < n; k++) {
            raw[2 * k] = (byte) (b.counts[k] >>> 8);
            raw[2 * k + 1] = (byte) b.counts[k];
        }
        System.arraycopy(b.wets, 0, raw, 2 * n, n);
        System.arraycopy(b.colours, 0, raw, 3 * n, n);
        Deflater d = new Deflater(Deflater.BEST_SPEED);
        try {
            d.setInput(raw);
            d.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(256 + n / 4);
            DataOutputStream o = new DataOutputStream(out);
            o.writeInt(MAGIC);
            o.writeShort(LeafCore.FORMAT_VERSION);
            o.writeShort(b.w);
            o.writeShort(b.h);
            o.writeDouble(b.savedHours);
            o.writeByte(b.season);
            o.writeFloat(b.progress);
            o.writeInt(raw.length);
            byte[] buf = new byte[4096];
            while (!d.finished()) {
                int m = d.deflate(buf);
                o.write(buf, 0, m);
            }
            o.flush();
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e); // in-memory streams do not fail
        } finally {
            d.end();
        }
    }

    /** Parses a file; {@code w, h} are the block size the caller expects. */
    public static Block decode(byte[] data, int w, int h) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        if (in.readInt() != MAGIC) throw new IOException("not a FallingLeaves block");
        int version = in.readShort();
        if (version != LeafCore.FORMAT_VERSION) throw new IOException("format " + version + ", expected " + LeafCore.FORMAT_VERSION);
        int fw = in.readShort(), fh = in.readShort();
        if (fw != w || fh != h) throw new IOException("block " + fw + "x" + fh + ", expected " + w + "x" + h);
        Block b = new Block(w, h);
        b.savedHours = in.readDouble();
        b.season = in.readByte();
        b.progress = in.readFloat();
        int rawLength = in.readInt();
        int n = w * h;
        if (rawLength != n * 4) throw new IOException("payload " + rawLength + ", expected " + n * 4);
        if (!Double.isFinite(b.savedHours) || !Float.isFinite(b.progress)) throw new IOException("bad header");
        int headerLength = 4 + 2 + 2 + 2 + 8 + 1 + 4 + 4;
        byte[] raw = new byte[rawLength];
        Inflater inf = new Inflater();
        try {
            inf.setInput(data, headerLength, data.length - headerLength);
            int got = 0;
            while (got < rawLength) {
                int m = inf.inflate(raw, got, rawLength - got);
                if (m == 0 && (inf.finished() || inf.needsInput() || inf.needsDictionary())) break;
                got += m;
            }
            if (got != rawLength || !inf.finished()) throw new IOException("truncated payload " + got + "/" + rawLength);
        } catch (DataFormatException e) {
            throw new IOException("damaged payload: " + e.getMessage(), e);
        } finally {
            inf.end();
        }
        for (int k = 0; k < n; k++) b.counts[k] = (char) (((raw[2 * k] & 0xff) << 8) | (raw[2 * k + 1] & 0xff));
        System.arraycopy(raw, 2 * n, b.wets, 0, n);
        System.arraycopy(raw, 3 * n, b.colours, 0, n);
        return b;
    }
}
