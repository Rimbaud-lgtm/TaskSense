# Reading a message together with the plan before it

Input: the plan spoken of earlier ("周五下午4点踢球") and the next message. Output: just talk / another time / it is off / a different event.
The model only says which of these it is. New times are read by the rules in `Conversation.kt`. A cancellation is always asked, never carried out alone.

- Network: 4-layer BERT encoder (24M parameters), started from an earlier checkpoint `cross.pt` (BAAI/bge-small-zh-v1.5 trained further on CrossWOZ). The INT8 result is `app/src/main/assets/semantic/followup-int8.onnx` (24 MB); its hash is in `model.sha256`.
- `cross.pt` itself (96 MB) is not in this repository. To train from scratch, save the public BGE weights as `{'state_dict': {'encoder.' + name: tensor}}` and pass that file instead; results will differ.
- Data: 36,000 pairs. 5,000 with public chat as "just talk" (KdConv 3,500, CrossWOZ 1,500, both Apache-2.0); 31,000 put together from hand-written parts (`make_data.py`). Public corpora have no labels for friends moving or dropping a plan.
- No private chats or notifications were used.

To run the scripts: Python 3.11+, `pip install torch transformers onnx onnxruntime numpy`. Licences of what the model was trained from: `../BGE-MIT.txt`, `../CrossWOZ-Apache-2.0.txt`; KdConv is Apache-2.0 too.

## Results (all right / all)

| Dialogs | Rules only | Rules + model |
|---|---|---|
| no. 3, `dialogs-model.tsv`, first opening | 36/50 | 42/50 (rules led; model label alone 48/50) |
| no. 4, `dialogs-final.tsv`, first opening, harder on purpose | 36/50 | **41/50** (model leads, as shipped) |

No. 4 in parts: another time 8/13 → 11/13, off 4/12 → 8/12, just talk 20/21 → 18/21, different event 4/4 → 4/4.
Of the wrong ones with the model: two chat lines were taken for a cancellation, which only asks.

Limits: the same author wrote the training parts and the exams, so real chats may do worse: UNVERIFIED. All four sets are now opened and only guard against getting worse.
The first training run was void: transformers 5 silently ignores `vocab_file=`, every character became [UNK]. `train.py` now asserts the vocabulary size.

    python make_data.py <folder with KdConv and CrossWOZ clones> pairs.jsonl
    python train.py pairs.jsonl cross.pt vocab.txt out 2
    python export.py out/followup.pt out vocab.txt
