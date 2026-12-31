// SPDX-License-Identifier: GPL-3.0-or-later
// A standalone filter: little-endian signed 16-bit mono PCM at 16 kHz -> UTF-8 SubRip.
use std::io::{self, Read, Write};
use tinyasr::{Models, Transcription, Word};

fn stamp(ms: u64) -> String {
    format!("{:02}:{:02}:{:02},{:03}", ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000)
}

#[derive(Default)]
struct Subtitles {
    japanese: bool,
    index: u64,
    end: u64,
}

// Japanese only. Estimate the noise floor on 20 ms frames and apply a
// single bounded gain per block. Skip silence, steady noise and normal levels.
fn quiet_speech(pcm: &mut [f32]) {
    let peak = pcm.iter().fold(0.0_f32, |m, x| m.max(x.abs())) * 32768.0;
    if !(24.0..1035.0).contains(&peak) { return; }
    let mut power: Vec<_> = pcm.chunks_exact(320)
        .map(|frame| frame.iter().map(|x| x*x).sum::<f32>() / 320.0).collect();
    if power.len() < 4 { return; }
    power.sort_unstable_by(f32::total_cmp);
    let floor = power[power.len()/6].sqrt() * 32768.0;
    if peak <= floor * 6.0 || (floor < 4.0 && peak >= 125.0) { return; }
    let gain = (16384.0 / peak).min(160.0);
    for sample in pcm { *sample *= gain; }
}

// Plan the whole utterance so that a greedy break cannot leave a one-kana
// tail. Keep the model's time spans, favor punctuation, particles and pauses.
fn japanese_breaks(words: &[Word]) -> Vec<usize> {
    let n = words.len();
    let mut cost = vec![f64::INFINITY; n + 1];
    let mut next = vec![0; n];
    cost[n] = 0.0;
    for start in (0..n).rev() {
        let mut len = 0;
        for i in start..n {
            let w = &words[i];
            len += w.text.chars().count();
            let seconds = (w.end - words[start].start) as f64;
            if i > start && (len > 26 || seconds > 4.5) { break; }
            let gap = words.get(i+1).map_or(1.0, |after| after.start - w.end);
            let punctuation = w.text.ends_with(['。','！','？','!','?']);
            let penalty = if gap > 0.16 || punctuation || w.text.ends_with(['、','，',',']) {
                0.0
            } else if w.text.ends_with(['は','に','を','で','が','と','て','も','ら']) {
                0.45
            } else { 1.0 };
            let score = cost[i+1] + 1.0 + penalty + ((len as f64 - 18.0) / 15.0).powi(2)
                + 4.0 * (1.0 - seconds).max(0.0).powi(2) + (5.0 - len as f64).max(0.0);
            if score < cost[start] {
                cost[start] = score;
                next[start] = i + 1;
            }
            if gap > 0.60 || punctuation { break; }
        }
    }
    next
}

impl Subtitles {
    fn emit(&mut self, mut words: &[Word], output: &mut impl Write) -> io::Result<()> {
        let breaks = self.japanese.then(|| japanese_breaks(words));
        let mut offset = 0;
        while let Some(first) = words.first() {
            let mut text = String::new();
            let mut last = 0;
            let limit = breaks.as_ref().map_or(words.len(), |next| next[offset] - offset);
            for (i, word) in words[..limit].iter().enumerate() {
                if !self.japanese && i > 0 && (word.end - first.start > 6.0 || word.start - words[i - 1].end > 0.9
                    || text.chars().count() + word.text.chars().count() > 42) {
                    break;
                }
                if !word.join && !text.is_empty() {
                    text.push(' ');
                }
                text.extend(word.text.chars().map(|c| if c.is_control() { ' ' } else { c }));
                last = i;
                if !self.japanese && word.end - first.start > 1.0 && text.ends_with(['。','！','？','.','!','?']) { break; }
            }
            if !text.trim().is_empty() {
                let start = ((first.start * 1000.0).round() as u64).max(self.end);
                self.end = ((words[last].end * 1000.0).round() as u64).max(start + 1);
                self.index += 1;
                writeln!(output, "{}\n{} --> {}\n{}\n", self.index, stamp(start), stamp(self.end), text.trim())?;
            }
            offset += last + 1;
            words = &words[last + 1..];
        }
        output.flush()
    }
}

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let args: Vec<String> = std::env::args().collect();
    if args.len() != 4 { return Err("usage: tinyasr-srt MODEL.tzf silero_vad.onnx LANG < input.s16le > output.srt".into()); }
    let models = Models::load_file(&args[1], &args[2])?;
    let japanese = args[3] == "ja";
    let mut task = Transcription::new(&models, &args[3], tinyasr::DEFAULT_BEAM)?;
    let mut subs = Subtitles { japanese, ..Subtitles::default() };
    let mut input = io::stdin().lock();
    let mut output = io::stdout().lock();
    let mut block = vec![0u8; if japanese { 16 * 32000 } else { 32000 }];
    loop {
        let mut n = 0;
        while n < block.len() {
            let size = input.read(&mut block[n..])?;
            if size == 0 { break; }
            n += size;
        }
        if n % 2 != 0 { return Err("incomplete PCM sample".into()); }
        let mut pcm: Vec<f32> = block[..n].chunks_exact(2)
            .map(|s| i16::from_le_bytes([s[0], s[1]]) as f32 / 32768.0).collect();
        if japanese { quiet_speech(&mut pcm); }
        for frame in pcm.chunks(16000) {
            task.push(frame);
            for words in task.by_ref() { subs.emit(&words, &mut output)?; }
        }
        if n < block.len() {
            task.finish();
            for words in task.by_ref() { subs.emit(&words, &mut output)?; }
            break;
        }
    }
    Ok(())
}
