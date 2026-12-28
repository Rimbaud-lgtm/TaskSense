"""export.py model.pt out_dir — ONNX and its INT8 form for the phone."""
import sys
m,o=sys.argv[1:3];sys.argv=['x','-','-',sys.argv[3],o,'1']
import torch,train
from pathlib import Path
from onnxruntime.quantization import quantize_dynamic,QuantType
net=train.Net();net.load_state_dict(torch.load(m));net.eval();e=train.enc(['明天下午3点开组会'],['改到四点'])
torch.onnx.export(net,(e.input_ids,e.attention_mask,e.token_type_ids),f'{o}/followup.onnx',input_names=['input_ids','attention_mask','token_type_ids'],output_names=['scores'],dynamic_axes={k:{0:'b',1:'n'} for k in('input_ids','attention_mask','token_type_ids')},opset_version=17,dynamo=False)
quantize_dynamic(f'{o}/followup.onnx',f'{o}/followup-int8.onnx',weight_type=QuantType.QInt8,per_channel=True)
