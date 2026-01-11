package com.serenegiant.encoder;

import java.io.IOException;
import java.nio.ByteBuffer;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.util.Log;

public class MediaAudioEncoder extends MediaEncoder
{
    private static final String TAG = "MediaAudioEncoder";

    private static final String MIME_TYPE = "audio/mp4a-latm";
    private static final int SAMPLE_RATE = 44100;
    private static final int BIT_RATE = 64000;
    public static final int SAMPLES_PER_FRAME = 1024;
    public static final int FRAMES_PER_BUFFER = 25;

    private AudioThread mAudioThread = null;
    private final boolean mEnabled;

    public MediaAudioEncoder(final MediaMuxerWrapper muxer, final MediaEncoderListener listener)
    {
        this(muxer, listener, true);
    }

    public MediaAudioEncoder(final MediaMuxerWrapper muxer, final MediaEncoderListener listener, 
                             final boolean enabled)
    {
        super(muxer, listener);
        mEnabled = enabled;
    }

    @Override
    protected void prepare() throws IOException
    {
        if (!mEnabled)
        {
            return;
        }
        
        mTrackIndex = -1;
        mMuxerStarted = mIsEOS = false;

        final MediaCodecInfo audioCodecInfo = selectAudioCodec(MIME_TYPE);
        if (audioCodecInfo == null)
        {
            Log.e(TAG, "Unable to find an appropriate codec for " + MIME_TYPE);
            return;
        }

        final MediaFormat audioFormat = MediaFormat.createAudioFormat(MIME_TYPE, SAMPLE_RATE, 1);
        audioFormat.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        audioFormat.setInteger(MediaFormat.KEY_CHANNEL_MASK, AudioFormat.CHANNEL_IN_MONO);
        audioFormat.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE);
        audioFormat.setInteger(MediaFormat.KEY_CHANNEL_COUNT, 1);

        mMediaCodec = MediaCodec.createEncoderByType(MIME_TYPE);
        mMediaCodec.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        mMediaCodec.start();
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

    @Override
    void startRecording()
    {
        super.startRecording();
        if (mEnabled && mMediaCodec != null)
        {
            if (mAudioThread == null)
            {
                mAudioThread = new AudioThread();
                mAudioThread.start();
            }
        }
    }

    @Override
    protected void release()
    {
        mAudioThread = null;
        super.release();
    }

    private static final int[] AUDIO_SOURCES = new int[]
    {
        MediaRecorder.AudioSource.MIC,
        MediaRecorder.AudioSource.DEFAULT,
        MediaRecorder.AudioSource.CAMCORDER,
        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
    };

    private class AudioThread extends Thread
    {
        @Override
        public void run()
        {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
            try
            {
                final int minBufferSize = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                int bufferSize = SAMPLES_PER_FRAME * FRAMES_PER_BUFFER;
                if (bufferSize < minBufferSize)
                    bufferSize = ((minBufferSize / SAMPLES_PER_FRAME) + 1) * SAMPLES_PER_FRAME * 2;

                AudioRecord audioRecord = null;
                for (final int source : AUDIO_SOURCES)
                {
                    try
                    {
                        audioRecord = new AudioRecord(
                            source, SAMPLE_RATE,
                            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize);
                        if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED)
                            audioRecord = null;
                    }
                    catch (final Exception e)
                    {
                        audioRecord = null;
                    }
                    if (audioRecord != null) break;
                }
                if (audioRecord != null)
                {
                    try
                    {
                        if (mIsCapturing)
                        {
                            final ByteBuffer buf = ByteBuffer.allocateDirect(SAMPLES_PER_FRAME);
                            int readBytes;
                            audioRecord.startRecording();
                            try
                            {
                                for (; mIsCapturing && !mRequestStop && !mIsEOS ;)
                                {
                                    buf.clear();
                                    readBytes = audioRecord.read(buf, SAMPLES_PER_FRAME);
                                    if (readBytes > 0)
                                    {
                                        buf.position(readBytes);
                                        buf.flip();
                                        encode(buf, readBytes, getPTSUs());
                                        frameAvailableSoon();
                                    }
                                }
                                frameAvailableSoon();
                            }
                            finally
                            {
                                audioRecord.stop();
                            }
                        }
                    }
                    finally
                    {
                        audioRecord.release();
                    }
                }
                else
                {
                    Log.e(TAG, "failed to initialize AudioRecord");
                }
            }
            catch (final Exception e)
            {
                Log.e(TAG, "AudioThread#run", e);
            }
        }
    }

    private static MediaCodecInfo selectAudioCodec(final String mimeType)
    {
        MediaCodecInfo result = null;
        @SuppressWarnings("deprecation")
        final int numCodecs = MediaCodecList.getCodecCount();
        LOOP: for (int i = 0; i < numCodecs; i++)
        {
            @SuppressWarnings("deprecation")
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
                    if (result == null)
                    {
                        result = codecInfo;
                        break LOOP;
                    }
                }
            }
        }
        return result;
    }
}
