package com.serenegiant.encoder;

import java.io.IOException;
import java.nio.ByteBuffer;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.util.Log;

public class MediaVideoBufferEncoder extends MediaEncoder implements IVideoEncoder
{
    private static final String TAG = "MediaVideoBufferEncoder";

    private static final String MIME_TYPE = "video/avc";
    private static final float BPP = 0.25f;

    private final int mWidth;
    private final int mHeight;
    private final int mFrameRate;
    private final int mBitRate;
    protected int mColorFormat;
    
    private byte[] mConvertBuffer;
    
    private boolean mFirstFrameLogged = false;
    
    private long mEncodedFrameCount = 0;
    
    private boolean mUseFixedFrameRateTimestamp = true;

    public MediaVideoBufferEncoder(final MediaMuxerWrapper muxer, final int width, final int height,
                                    final MediaEncoderListener listener)
    {
        this(muxer, width, height, 30, 0, listener);
    }

    public MediaVideoBufferEncoder(final MediaMuxerWrapper muxer, final int width, final int height,
                                    final int frameRate, final int bitRate,
                                    final MediaEncoderListener listener)
    {
        super(muxer, listener);
        Log.i(TAG, "MediaVideoBufferEncoder: " + width + "x" + height + "@" + frameRate);
        mWidth = width;
        mHeight = height;
        mFrameRate = frameRate;
        mBitRate = bitRate > 0 ? bitRate : calcBitRate(width, height, frameRate);
    }

    public void encode(final ByteBuffer buffer)
    {
        synchronized (mSync)
        {
            if (!mIsCapturing || mRequestStop) return;
        }
        long pts = getFramePTS();
        mEncodedFrameCount++;
        encode(buffer, buffer.capacity(), pts);
    }
    
    private long getFramePTS()
    {
        if (mUseFixedFrameRateTimestamp)
        {
            long frameIntervalUs = 1000000L / mFrameRate;
            return mEncodedFrameCount * frameIntervalUs;
        }
        else
        {
            return getPTSUs();
        }
    }
    
    public void setUseFixedFrameRateTimestamp(boolean useFixed)
    {
        mUseFixedFrameRateTimestamp = useFixed;
    }

    public void encode(final byte[] data, final int length)
    {
        synchronized (mSync)
        {
            if (!mIsCapturing || mRequestStop) return;
        }
        
        byte[] frameData = data;
        int frameLength = length;
        
        if (!mFirstFrameLogged && data != null && data.length > 0)
        {
            mFirstFrameLogged = true;
            int ySize = mWidth * mHeight;
            int uSize = ySize / 4;
        }
        
        if (mColorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar)
        {
            frameData = convertI420ToNV12(data, mWidth, mHeight);
            frameLength = frameData.length;
        }
        
        long pts = getFramePTS();
        mEncodedFrameCount++;
        
        encode(frameData, frameLength, pts);
    }
    
    private byte[] convertI420ToNV12(byte[] i420, int width, int height)
    {
        int frameSize = width * height;
        int chromaSize = frameSize / 4;
        
        if (mConvertBuffer == null || mConvertBuffer.length != i420.length)
        {
            mConvertBuffer = new byte[i420.length];
        }
        
        System.arraycopy(i420, 0, mConvertBuffer, 0, frameSize);
        
        int uOffset = frameSize;
        int vOffset = frameSize + chromaSize;
        int uvOffset = frameSize;
        
        for (int i = 0; i < chromaSize; i++)
        {
            mConvertBuffer[uvOffset + i * 2] = i420[uOffset + i];
            mConvertBuffer[uvOffset + i * 2 + 1] = i420[vOffset + i];
        }
        
        return mConvertBuffer;
    }

    public void encodeWithTimestamp(final ByteBuffer buffer, final long timestampUs)
    {
        synchronized (mSync)
        {
            if (!mIsCapturing || mRequestStop) return;
        }
        encode(buffer, buffer.capacity(), timestampUs);
    }

    @Override
    protected void prepare() throws IOException
    {
        Log.i(TAG, "prepare: " + mWidth + "x" + mHeight + "@" + mFrameRate + "fps, bitrate=" + mBitRate);
        mTrackIndex = -1;
        mMuxerStarted = mIsEOS = false;

        final MediaCodecInfo videoCodecInfo = selectVideoCodec(MIME_TYPE);
        if (videoCodecInfo == null)
        {
            Log.e(TAG, "Unable to find an appropriate codec for " + MIME_TYPE);
            return;
        }
        Log.i(TAG, "Selected codec: " + videoCodecInfo.getName() + ", colorFormat: " + getColorFormatName());

        final MediaFormat format = MediaFormat.createVideoFormat(MIME_TYPE, mWidth, mHeight);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, mColorFormat);
        format.setInteger(MediaFormat.KEY_BIT_RATE, mBitRate);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, mFrameRate);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        Log.i(TAG, "MediaFormat: " + format);

        mMediaCodec = MediaCodec.createEncoderByType(MIME_TYPE);
        mMediaCodec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        mMediaCodec.start();
        Log.i(TAG, "Encoder started successfully");
        if (mListener != null)
        {
            try
            {
                mListener.onPrepared(this);
            }
            catch (final Exception e)
            {
                Log.e(TAG, "prepare:", e);
            }
        }
    }

    private int calcBitRate(int width, int height, int frameRate)
    {
        final int bitrate = (int)(BPP * frameRate * width * height);
        Log.i(TAG, String.format("bitrate=%5.2f[Mbps]", bitrate / 1024f / 1024f));
        return bitrate;
    }

    @SuppressWarnings("deprecation")
    protected final MediaCodecInfo selectVideoCodec(final String mimeType)
    {
        final int numCodecs = MediaCodecList.getCodecCount();
        for (int i = 0; i < numCodecs; i++)
        {
            final MediaCodecInfo codecInfo = MediaCodecList.getCodecInfoAt(i);

            if (!codecInfo.isEncoder())
            {
                continue;
            }
            final String[] types = codecInfo.getSupportedTypes();
            for (String type : types)
            {
                if (type.equalsIgnoreCase(mimeType))
                {
                    final int format = selectColorFormat(codecInfo, mimeType);
                    if (format > 0)
                    {
                        mColorFormat = format;
                        return codecInfo;
                    }
                }
            }
        }
        return null;
    }

    protected static int selectColorFormat(final MediaCodecInfo codecInfo, final String mimeType)
    {
        int result = 0;
        final MediaCodecInfo.CodecCapabilities caps;
        try
        {
            Thread.currentThread().setPriority(Thread.MAX_PRIORITY);
            caps = codecInfo.getCapabilitiesForType(mimeType);
        }
        finally
        {
            Thread.currentThread().setPriority(Thread.NORM_PRIORITY);
        }
        for (int colorFormat : caps.colorFormats)
        {
            if (isRecognizedVideoFormat(colorFormat))
            {
                if (result == 0)
                    result = colorFormat;
                break;
            }
        }
        if (result == 0)
            Log.e(TAG, "couldn't find a good color format for " + codecInfo.getName() + " / " + mimeType);
        return result;
    }

    private static final int QCOM_COLOR_FormatYVU420SemiPlanar = 0x7FA30C00;
    private static final int QCOM_COLOR_FormatYVU420SemiPlanar32m = 0x7FA30C04;
    private static final int QCOM_COLOR_FormatYUV420PackedSemiPlanar64x32Tile2m8ka = 0x7FA30C03;
    
    protected static int[] recognizedFormats;
    static
    {
        recognizedFormats = new int[]
        {
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
        };
    }
    
    public boolean isNV12Format()
    {
        return mColorFormat == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar;
    }
    
    private static boolean isRecognizedVideoFormat(final int colorFormat)
    {
        for (int recognizedFormat : recognizedFormats)
        {
            if (recognizedFormat == colorFormat)
            {
                return true;
            }
        }
        return false;
    }
    
    public String getColorFormatName()
    {
        switch (mColorFormat)
        {
            case MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar:
                return "NV12 (SemiPlanar=21)";
            case MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar:
                return "I420 (Planar=19)";
            case QCOM_COLOR_FormatYVU420SemiPlanar:
                return "QCOM NV21 (0x7FA30C00)";
            case QCOM_COLOR_FormatYVU420SemiPlanar32m:
                return "QCOM NV12 (0x7FA30C04)";
            default:
                return "Unknown (0x" + Integer.toHexString(mColorFormat) + ")";
        }
    }
}
