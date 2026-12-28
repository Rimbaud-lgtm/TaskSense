"""predict.py model.pt|model.onnx vocab.txt pairs.tsv out.tsv — scores in the order NONE MOVE CANCEL ADD."""
import sys
sys.argv,(m,v,i,o)=['x','-','-',sys.argv[2],'/tmp','1'],sys.argv[1:5]
import numpy as np,torch,train
rows=[l.rstrip('\n').split('\t') for l in open(i,encoding='utf-8') if l.strip()]
if m.endswith('.pt'):net=train.Net();net.load_state_dict(torch.load(m));p=train.predict(net,rows)
else:
    import onnxruntime as ort;s=ort.InferenceSession(m);p=[]
    for a,b in rows:
        e=train.enc([a],[b]);x=s.run(None,{k:e[k].numpy() for k in('input_ids','attention_mask','token_type_ids')})[0][0];x=np.exp(x-x.max());p.append(x/x.sum())
open(o,'w',encoding='utf-8').write(''.join('\t'.join(r[:2]+[f'{q:.4f}' for q in y])+'\n' for r,y in zip(rows,p)))
