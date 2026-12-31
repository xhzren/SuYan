// SPDX-License-Identifier: MIT
// Persistent, local-only worker for the pinned HY-MT1.5 model. One line in, one line out.
#include <stdio.h>
#include <string.h>
#include <sys/resource.h>
#include "llama.h"

enum { MAX_INPUT = 320, MAX_OUTPUT = 96 };
static int decode(struct llama_context *ctx, struct llama_batch_ext *batch,
                  const llama_token *tokens, int n, llama_pos start) {
    llama_batch_ext_clear(batch);
    for (int i = 0; i < n; ++i) {
        llama_pos pos = start + i;
        int idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (idx < 0 || !llama_batch_ext_set_pos(batch, idx, &pos) ||
            !llama_batch_ext_set_output_logits(batch, idx, i == n - 1)) return -1;
    }
    return llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch);
}

int main(int argc, char **argv) {
    if (argc != 4) return 2;
    setpriority(PRIO_PROCESS, 0, 10);
    ggml_backend_load_all_from_path(argv[1]);
    if (!ggml_backend_reg_count()) return 3;
    llama_backend_init();
    struct llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    mp.use_extra_bufts = false; // Keep the model memory-mapped rather than repacking a second copy.
    struct llama_model *model = llama_model_load_from_file(argv[2], mp);
    if (!model) return 4;
    const struct llama_vocab *vocab = llama_model_get_vocab(model);
    struct llama_context_params cp = llama_context_default_params();
    cp.n_ctx = 512;
    cp.n_batch = 512;
    cp.n_ubatch = 64;
    cp.n_threads = cp.n_threads_batch = 2;
    struct llama_context *ctx = llama_init_from_model(model, cp);
    if (!ctx) return 5;
    struct llama_sampler *sampler = llama_sampler_init_greedy();
    struct llama_batch_ext *batch = llama_batch_ext_init(ctx);
    if (!batch || !sampler) return 6;
    // Only the instruction is cached. An input cue can never supply chat control tokens.
    llama_token prefix[128], assistant, tokens[MAX_INPUT+1], output[MAX_OUTPUT];
    const char *end = "<｜hy_Assistant｜>";
    int keep = llama_tokenize(vocab, argv[3], strlen(argv[3]), prefix, 128, true, true);
    if (keep <= 0 || keep + MAX_INPUT + MAX_OUTPUT + 1 > 512 ||
        llama_tokenize(vocab, end, strlen(end), &assistant, 1, false, true) != 1 ||
        prefix[0] != 120006 || assistant != 120007 || decode(ctx, batch, prefix, keep, 0)) return 6;

    char line[4096], result[4096];
    while (fgets(line, sizeof line, stdin)) {
        size_t len = strcspn(line, "\r\n");
        if (!line[len]) return 7;
        int n = llama_tokenize(vocab, line, len, tokens, MAX_INPUT, false, false);
        if (n <= 0) { puts(""); fflush(stdout); continue; }
        if (!llama_memory_seq_rm(llama_get_memory(ctx), 0, keep, -1)) return 8;
        tokens[n] = assistant;
        if (decode(ctx, batch, tokens, n+1, keep)) return 9;
        int used = 0;
        while (used < MAX_OUTPUT) {
            llama_token next = llama_sampler_sample(sampler, ctx, -1);
            if (llama_vocab_is_eog(vocab, next)) break;
            output[used++] = next;
            if (decode(ctx, batch, &next, 1, keep+n+used)) return 10;
        }
        int count = used == MAX_OUTPUT ? 0 :
            llama_detokenize(vocab, output, used, result, sizeof result-1, true, false);
        if (count < 0) count = 0;
        for (int i=0; i<count; i++) if ((unsigned char)result[i] < 32) result[i] = ' ';
        result[count] = 0;
        if (puts(result) < 0 || fflush(stdout)) break;
    }
    llama_batch_ext_free(batch);
    llama_sampler_free(sampler);
    llama_free(ctx);
    llama_model_free(model);
    llama_backend_free();
    return 0;
}
