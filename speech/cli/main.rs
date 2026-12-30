// SPDX-License-Identifier: GPL-3.0-or-later
// A standalone filter: little-endian signed 16-bit mono PCM at 16 kHz -> UTF-8 SubRip.
use std::io::{self, Read, Write};
use tinyasr::{Models, Transcription, Word};

fn stamp(ms: u64) -> String {
    format!("{:02}:{:02}:{:02},{:03}", ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000)
}

#[derive(Default)]
struct Subtitles {
    index: u64,
    end: u64,
}

impl Subtitles {
    fn emit(&mut self, mut words: &[Word], output: &mut impl Write) -> io::Result<()> {
        while let Some(first) = words.first() {
            let mut text = String::new();
            let mut last = 0;
            for (i, word) in words.iter().enumerate() {
                if i > 0 && (word.end - first.start > 6.0 || word.start - words[i - 1].end > 0.9
                    || text.chars().count() + word.text.chars().count() > 42) {
                    break;
                }
                if !word.join && !text.is_empty() {
                    text.push(' ');
                }
                text.extend(word.text.chars().map(|c| if c.is_control() { ' ' } else { c }));
                last = i;
                if word.end - first.start > 1.0 && text.ends_with(['。','！','？','.','!','?']) { break; }
            }
            if !text.trim().is_empty() {
                let start = ((first.start * 1000.0).round() as u64).max(self.end);
                self.end = ((words[last].end * 1000.0).round() as u64).max(start + 1);
                self.index += 1;
                writeln!(output, "{}\n{} --> {}\n{}\n", self.index, stamp(start), stamp(self.end), text.trim())?;
            }
            words = &words[last + 1..];
        }
        output.flush()
    }
}

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let args: Vec<String> = std::env::args().collect();
    if args.len() != 4 { return Err("usage: tinyasr-srt MODEL.tzf silero_vad.onnx LANG < input.s16le > output.srt".into()); }
    let models = Models::load_file(&args[1], &args[2])?;
    let mut task = Transcription::new(&models, &args[3], tinyasr::DEFAULT_BEAM)?;
    let mut subs = Subtitles::default();
    let mut input = io::stdin().lock();
    let mut output = io::stdout().lock();
    let mut block = [0u8; 32000];
    loop {
        let mut n = 0;
        while n < block.len() {
            let size = input.read(&mut block[n..])?;
            if size == 0 { break; }
            n += size;
        }
        if n % 2 != 0 { return Err("incomplete PCM sample".into()); }
        let pcm: Vec<f32> = block[..n].chunks_exact(2)
            .map(|s| i16::from_le_bytes([s[0], s[1]]) as f32 / 32768.0).collect();
        task.push(&pcm);
        if n < block.len() { task.finish(); }
        for words in task.by_ref() { subs.emit(&words, &mut output)?; }
        if n < block.len() { break; }
    }
    Ok(())
}
