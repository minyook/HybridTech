// Embed imported source paragraphs locally; preserve all existing document vectors.
import {readFile,writeFile} from 'node:fs/promises';
import {createRequire} from 'node:module';
import {fileURLToPath} from 'node:url';
import path from 'node:path';
const root=fileURLToPath(new URL('../',import.meta.url));
const require=createRequire(import.meta.url),ort=require('onnxruntime-node');
const source=JSON.parse(await readFile(path.join(root,'tmp/sis-ingest/sis-passages.json'),'utf8'));
const target=path.join(root,'app/src/main/assets/knowledge/semantic-index-v1.json');
const index=JSON.parse(await readFile(target,'utf8'));
const session=await ort.InferenceSession.create(path.join(root,'app/src/main/assets/semantic-model/onnx/model_q4.onnx'),{
 executionProviders:['cpu'],intraOpNumThreads:2,interOpNumThreads:1,enableMemPattern:false,
});
const rows=[];
try {
 for(const {passage,ids} of source.items){
  const output=await session.run({
   input_ids:new ort.Tensor('int64',BigInt64Array.from(ids,BigInt),[1,ids.length]),
   attention_mask:new ort.Tensor('int64',BigInt64Array.from(ids,()=>1n),[1,ids.length]),
  });
  const raw=Array.from(output.sentence_embedding.data);
  const norm=Math.sqrt(raw.reduce((s,x)=>s+x*x,0));
  if(raw.length!==768||!Number.isFinite(norm)||norm<=0)throw Error('Invalid document embedding');
  rows.push({...passage,vector:raw.map(x=>Math.fround(x/norm))});
 }
}finally{await session.release();}
index.passages=index.passages.filter(x=>x.documentId!==source.metadata.documentId).concat(rows);
index.version=Math.max(2,index.version);
index.corpusSha256=source.metadata.corpusSha256;
await writeFile(target,JSON.stringify(index));
console.log(JSON.stringify({newPassages:rows.length,totalPassages:index.passages.length,dimensions:768,documentId:source.metadata.documentId}));
