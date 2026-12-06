package com.seekstars.muselauncher;

import android.content.Context;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.media.ToneGenerator;
import android.net.Uri;

/**
 * 任务完成提示音：优先播系统默认通知铃声，拿不到时退化为双音提示音。
 * 在主线程调用即可（Ringtone.play 本身异步），失败静默不打扰。
 */
final class CompletionSoundPlayer {

    private static ToneGenerator fallbackGenerator;

    private CompletionSoundPlayer() {
    }

    static void play(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        try {
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            if (uri != null) {
                Ringtone ringtone = RingtoneManager.getRingtone(app, uri);
                if (ringtone != null) {
                    ringtone.play();
                    return;
                }
            }
        } catch (Exception ignored) {
            // 个别 ROM 上默认铃声可能不可用，退化到提示音
        }
        try {
            if (fallbackGenerator == null) {
                fallbackGenerator = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80);
            }
            fallbackGenerator.startTone(ToneGenerator.TONE_PROP_BEEP2, 450);
        } catch (Exception ignored) {
        }
    }
}
