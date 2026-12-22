package com.zakponeck.orangegba;

import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.*;
import android.media.MediaFormat;

/** Codificador MP4 (H.264) mínimo para grabaciones cortas del juego. Código propio. */
public class Mp4Encoder {
    public static boolean encode(List<Bitmap> frames, int fps, File out) {
        if (frames == null || frames.size() < 2) return false;
        int w = frames.get(0).getWidth(), h = frames.get(0).getHeight();
        w = Math.max(16, (w / 2) * 2); h = Math.max(16, (h / 2) * 2);
        MediaCodec codec = null; MediaMuxer muxer = null;
        try {
            MediaFormat fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 900_000);
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int track = -1; boolean muxStarted = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long frameUs = 1_000_000L / Math.max(1, fps);
            for (int i = 0; i <= frames.size(); i++) {
                int inIdx = codec.dequeueInputBuffer(10_000);
                if (inIdx >= 0) {
                    ByteBuffer in = codec.getInputBuffer(inIdx);
                    if (i < frames.size()) {
                        byte[] yuv = toYuv420(frames.get(i), w, h);
                        in.clear(); in.put(yuv);
                        codec.queueInputBuffer(inIdx, 0, yuv.length, i * frameUs, 0);
                    } else {
                        codec.queueInputBuffer(inIdx, 0, 0, i * frameUs,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    }
                }
                int outIdx;
                while ((outIdx = codec.dequeueOutputBuffer(info, 10_000)) >= 0
                        || outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (!muxStarted) { track = muxer.addTrack(codec.getOutputFormat()); muxer.start(); muxStarted = true; }
                        continue;
                    }
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if (muxStarted && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        outBuf.position(info.offset); outBuf.limit(info.offset + info.size);
                        muxer.writeSampleData(track, outBuf, info);
                    }
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    codec.releaseOutputBuffer(outIdx, false);
                    if (eos) break;
                }
            }
            return muxStarted && out.length() > 0;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (codec != null) { codec.stop(); codec.release(); } } catch (Exception ignored) {}
            try { if (muxer != null) { muxer.stop(); muxer.release(); } } catch (Exception ignored) {}
        }
    }


    private static class Sample { byte[] data; long pts; int flags; boolean audio; Sample(byte[] d,long p,int f,boolean a){data=d;pts=p;flags=f;audio=a;} }
    public static boolean encodeWithAudio(List<Bitmap> frames,int fps,byte[] pcmStereo,int sampleRate,File out){
        if(pcmStereo==null||pcmStereo.length<4096) return encode(frames,fps,out);
        int w=Math.max(16,(frames.get(0).getWidth()/2)*2), h=Math.max(16,(frames.get(0).getHeight()/2)*2);
        MediaCodec vcodec=null, acodec=null; MediaMuxer muxer=null;
        try{
            MediaFormat vfmt=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,w,h);
            vfmt.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            vfmt.setInteger(MediaFormat.KEY_BIT_RATE,900_000);vfmt.setInteger(MediaFormat.KEY_FRAME_RATE,fps);vfmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
            vcodec=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);vcodec.configure(vfmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);vcodec.start();
            MediaFormat afmt=MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,sampleRate,2);
            afmt.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            afmt.setInteger(MediaFormat.KEY_BIT_RATE,128_000);afmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,16384);
            acodec=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);acodec.configure(afmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);acodec.start();
            List<Sample> samples=new ArrayList<>(); MediaFormat vOut=null,aOut=null;
            long frameUs=1_000_000L/Math.max(1,fps);
            for(int i=0;i<=frames.size();i++){
                int idx=vcodec.dequeueInputBuffer(10_000);
                if(idx>=0){ByteBuffer in=vcodec.getInputBuffer(idx);if(i<frames.size()){byte[] yuv=toYuv420(frames.get(i),w,h);in.clear();in.put(yuv);vcodec.queueInputBuffer(idx,0,yuv.length,i*frameUs,0);}else vcodec.queueInputBuffer(idx,0,0,i*frameUs,MediaCodec.BUFFER_FLAG_END_OF_STREAM);}
                MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();int o;
                while((o=vcodec.dequeueOutputBuffer(info,10_000))>=0||o==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    if(o==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){vOut=vcodec.getOutputFormat();continue;}
                    if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){ByteBuffer b=vcodec.getOutputBuffer(o);byte[] d=new byte[info.size];b.position(info.offset);b.limit(info.offset+info.size);b.get(d);samples.add(new Sample(d,info.presentationTimeUs,info.flags,false));}
                    boolean eos=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;vcodec.releaseOutputBuffer(o,false);if(eos)break;
                }
            }
            int pos=0; boolean aEos=false;
            while(!aEos){
                int idx=acodec.dequeueInputBuffer(10_000);
                if(idx>=0){ByteBuffer in=acodec.getInputBuffer(idx);in.clear();int chunk=Math.min(4096,pcmStereo.length-pos);
                    if(chunk>0){in.put(pcmStereo,pos,chunk);long pts=(pos/4)*1_000_000L/sampleRate;acodec.queueInputBuffer(idx,0,chunk,pts,0);pos+=chunk;}
                    else acodec.queueInputBuffer(idx,0,0,(pcmStereo.length/4)*1_000_000L/sampleRate,MediaCodec.BUFFER_FLAG_END_OF_STREAM);}
                MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();int o;
                while((o=acodec.dequeueOutputBuffer(info,10_000))>=0||o==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    if(o==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){aOut=acodec.getOutputFormat();continue;}
                    if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){ByteBuffer b=acodec.getOutputBuffer(o);byte[] d=new byte[info.size];b.position(info.offset);b.limit(info.offset+info.size);b.get(d);samples.add(new Sample(d,info.presentationTimeUs,info.flags,true));}
                    aEos=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;acodec.releaseOutputBuffer(o,false);if(aEos)break;
                }
            }
            if(vOut==null||aOut==null||samples.isEmpty())return false;
            samples.sort(Comparator.comparingLong(x->x.pts));
            muxer=new MediaMuxer(out.getAbsolutePath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int vt=muxer.addTrack(vOut), at=muxer.addTrack(aOut);muxer.start();
            for(Sample sm:samples){MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();info.offset=0;info.size=sm.data.length;info.presentationTimeUs=sm.pts;info.flags=sm.flags;muxer.writeSampleData(sm.audio?at:vt,ByteBuffer.wrap(sm.data),info);}
            muxer.stop();return out.length()>0;
        }catch(Exception e){return false;}
        finally{try{if(vcodec!=null){vcodec.stop();vcodec.release();}}catch(Exception ignored){}try{if(acodec!=null){acodec.stop();acodec.release();}}catch(Exception ignored){}try{if(muxer!=null){muxer.release();}}catch(Exception ignored){}}
    }
    private static byte[] toYuv420(Bitmap bmp, int w, int h) {
        Bitmap scaled = (bmp.getWidth() == w && bmp.getHeight() == h) ? bmp
                : Bitmap.createScaledBitmap(bmp, w, h, false);
        int[] px = new int[w * h];
        scaled.getPixels(px, 0, w, 0, 0, w, h);
        if (scaled != bmp) scaled.recycle();
        byte[] yuv = new byte[w * h * 3 / 2];
        int ySize = w * h;
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                int c = px[j * w + i];
                int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
                int y = ((66 * r + 129 * g + 25 * b + 128) >> 8) + 16;
                yuv[j * w + i] = (byte) Math.max(0, Math.min(255, y));
                if ((j & 1) == 0 && (i & 1) == 0) {
                    int u = ((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128;
                    int v = ((112 * r - 94 * g - 18 * b + 128) >> 8) + 128;
                    int idx = ySize + (j / 2) * w + i;
                    yuv[idx] = (byte) Math.max(0, Math.min(255, u));
                    yuv[idx + 1] = (byte) Math.max(0, Math.min(255, v));
                }
            }
        }
        return yuv;
    }
}
