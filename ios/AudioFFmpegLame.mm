#import "AudioFFmpegLame.h"
#import <lame/lame.h>

@implementation AudioFFmpegLame

+ (BOOL)encodeWavFile:(NSString *)wavPath
            toMp3File:(NSString *)mp3Path
          bitrateKbps:(int)bitrateKbps
              quality:(int)quality
                error:(NSError **)error {
    FILE *wavFile = fopen([wavPath UTF8String], "rb");
    if (!wavFile) {
        if (error) *error = [NSError errorWithDomain:@"AudioFFmpegLame" code:-1 userInfo:@{NSLocalizedDescriptionKey: @"Failed to open WAV file"}];
        return NO;
    }

    // Walk the RIFF chunks: FFmpeg puts a LIST chunk before "data", so the header is not 44 bytes
    int numChannels = 0, sampleRate = 0, bitsPerSample = 0;
    BOOL foundData = NO;
    unsigned char riff[12], chunk[8], fmt[16];
    if (fread(riff, 1, 12, wavFile) == 12) {
        while (fread(chunk, 1, 8, wavFile) == 8) {
            if (memcmp(chunk, "data", 4) == 0) { foundData = YES; break; }
            long size = chunk[4] | (chunk[5] << 8) | (chunk[6] << 16) | ((long)chunk[7] << 24);
            long skip = size + (size & 1);
            if (memcmp(chunk, "fmt ", 4) == 0 && size >= 16) {
                if (fread(fmt, 1, 16, wavFile) != 16) break;
                numChannels = fmt[2] | (fmt[3] << 8);
                sampleRate = fmt[4] | (fmt[5] << 8) | (fmt[6] << 16) | (fmt[7] << 24);
                bitsPerSample = fmt[14] | (fmt[15] << 8);
                skip -= 16;
            }
            if (fseek(wavFile, skip, SEEK_CUR) != 0) break;
        }
    }
    if (!foundData || numChannels < 1) {
        fclose(wavFile);
        if (error) *error = [NSError errorWithDomain:@"AudioFFmpegLame" code:-2 userInfo:@{NSLocalizedDescriptionKey: @"Invalid WAV header"}];
        return NO;
    }

    if (bitsPerSample != 16) {
        fclose(wavFile);
        if (error) *error = [NSError errorWithDomain:@"AudioFFmpegLame" code:-3 userInfo:@{NSLocalizedDescriptionKey: [NSString stringWithFormat:@"Expected 16-bit PCM WAV, got %d-bit", bitsPerSample]}];
        return NO;
    }

    FILE *mp3File = fopen([mp3Path UTF8String], "wb");
    if (!mp3File) {
        fclose(wavFile);
        if (error) *error = [NSError errorWithDomain:@"AudioFFmpegLame" code:-4 userInfo:@{NSLocalizedDescriptionKey: @"Failed to create MP3 file"}];
        return NO;
    }

    lame_t lame = lame_init();
    lame_set_in_samplerate(lame, sampleRate);
    lame_set_num_channels(lame, numChannels);
    lame_set_out_samplerate(lame, sampleRate);
    lame_set_brate(lame, bitrateKbps);
    lame_set_quality(lame, quality);
    lame_init_params(lame);

    const int CHUNK = 8192;
    int read_bytes = 0;
    int write_bytes = 0;
    
    // 16-bit means 2 bytes per sample. For interleaved, total buffer size is CHUNK * numChannels.
    short int pcm_buffer[CHUNK * numChannels];
    unsigned char mp3_buffer[(int)(CHUNK * numChannels * 1.25 + 7200)];

    while ((read_bytes = (int)fread(pcm_buffer, sizeof(short int), CHUNK * numChannels, wavFile)) > 0) {
        int num_samples = read_bytes / numChannels;
        if (numChannels == 2) {
            write_bytes = lame_encode_buffer_interleaved(lame, pcm_buffer, num_samples, mp3_buffer, sizeof(mp3_buffer));
        } else {
            write_bytes = lame_encode_buffer(lame, pcm_buffer, pcm_buffer, num_samples, mp3_buffer, sizeof(mp3_buffer));
        }
        if (write_bytes > 0) {
            fwrite(mp3_buffer, 1, write_bytes, mp3File);
        }
    }

    write_bytes = lame_encode_flush(lame, mp3_buffer, sizeof(mp3_buffer));
    if (write_bytes > 0) {
        fwrite(mp3_buffer, 1, write_bytes, mp3File);
    }

    lame_close(lame);
    fclose(mp3File);
    fclose(wavFile);

    return YES;
}

@end
