"""Fine-tune the project's small Chinese encoder to read a message together with the plan before it.
Usage: train.py pairs.jsonl start.pt vocab.txt out_dir seed. Chooses the epoch on already opened dialogs only."""
import json,sys,time,random
from pathlib import Path
import numpy as np,torch
from transformers import BertConfig,BertModel,BertTokenizer
pairs,start,vocab,out,seed=sys.argv[1:6];seed=int(seed);out=Path(out);out.mkdir(parents=True,exist_ok=True)
ROOT=Path(__file__).resolve().parents[2];L=['NONE','MOVE','CANCEL','ADD'];torch.manual_seed(seed);random.seed(seed)
tok=BertTokenizer(vocab={w.rstrip('\n'):i for i,w in enumerate(open(vocab,encoding='utf-8'))},do_lower_case=True);assert len(tok)==21128 # vocab_file= is silently ignored by transformers 5
class Net(torch.nn.Module):
    def __init__(s):
        super().__init__();s.encoder=BertModel(BertConfig(vocab_size=21128,hidden_size=512,num_hidden_layers=4,num_attention_heads=8,intermediate_size=2048,max_position_embeddings=512),add_pooling_layer=False);s.head=torch.nn.Linear(512,4)
    def forward(s,i,m,t):return s.head(torch.nn.functional.dropout(s.encoder(input_ids=i,attention_mask=m,token_type_ids=t).last_hidden_state[:,0],.1,s.training))
def enc(a,b):return tok(a,b,padding=True,truncation=True,max_length=80,return_tensors='pt')
def predict(net,rows):
    net.eval();o=[]
    with torch.no_grad():
        for i in range(0,len(rows),64):
            e=enc([r[0] for r in rows[i:i+64]],[r[1] for r in rows[i:i+64]]);o.append(net(e.input_ids,e.attention_mask,e.token_type_ids).softmax(-1))
    return torch.cat(o).numpy()
def exam(name):
    return [l.split('\t') for l in (ROOT/f'tests/fixtures/everyday/{name}.tsv').read_text(encoding='utf-8').splitlines() if l.strip()]
def score(net,rows,show=False):
    p=predict(net,rows);n={}
    for r,q in zip(rows,p):
        k=r[2].split()[0];g=L[int(q.argmax())];ok=g in('NONE','ADD') if k=='ADDORNONE' else g==k
        c=n.setdefault(k.replace('ADDORNONE','NONE'),[0,0]);c[1]+=1;c[0]+=ok
        if show and not ok:print('  BAD',k,'got',g,round(float(q.max()),2),r[0],'→',r[1])
    return n
if __name__=='__main__':
    data=[json.loads(l) for l in open(pairs,encoding='utf-8')]
    net=Net();sd=torch.load(start,map_location='cpu',weights_only=True)['state_dict']
    miss,_=net.load_state_dict({k:v for k,v in sd.items() if k.startswith('encoder.')and'pooler'not in k},strict=False);print('missing',miss)
    dev=exam('dialogs')+exam('dialogs-sealed')+exam('dialogs-check')
    opt=torch.optim.AdamW([dict(params=net.encoder.parameters(),lr=5e-5),dict(params=net.head.parameters(),lr=1e-3)],weight_decay=.01)
    EP,B=2,32;steps=EP*(len(data)//B);sch=torch.optim.lr_scheduler.LambdaLR(opt,lambda s:min(1,(s+1)/200)*max(.02,1-s/steps))
    best=-1;t=time.time()
    for ep in range(EP):
        random.shuffle(data);order=[]
        for i in range(0,len(data),B*40):order+=sorted(data[i:i+B*40],key=lambda r:len(r['a'])+len(r['b']))
        bs=[order[i:i+B] for i in range(0,len(order)-B,B)];random.shuffle(bs);net.train();tot=0
        for b in bs:
            e=enc([r['a'] for r in b],[r['b'] for r in b]);loss=torch.nn.functional.cross_entropy(net(e.input_ids,e.attention_mask,e.token_type_ids),torch.tensor([L.index(r['y']) for r in b]),label_smoothing=.05)
            loss.backward();torch.nn.utils.clip_grad_norm_(net.parameters(),1);opt.step();opt.zero_grad();sch.step();tot+=loss.item()
        n=score(net,dev);s=np.mean([a/b for a,b in n.values()]);print(f'epoch {ep+1} loss {tot/len(bs):.3f} dev {n} mean {s:.3f} {time.time()-t:.0f}s',flush=True)
        if s>best:best=s;torch.save(net.state_dict(),out/'followup.pt')
    net.load_state_dict(torch.load(out/'followup.pt'));print('chosen');score(net,dev,True)
