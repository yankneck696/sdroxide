"""A stand-in TCI rig for SDRoxide to drive: one carrier 1 kHz above 14.2 MHz, and a log of what
it was asked to transmit. Used by smoke.py."""
import asyncio,struct,time,math,numpy as np,websockets
R=192000; t0=time.time(); keyed=False; heard=[]
def log(*a): print(f"{time.time()-t0:7.2f}",*a,flush=True)
async def h(ws,*_):
  global keyed
  st={'vfo':14200000}
  for l in ["protocol:ExpertSDR3,1.9;","device:FakeRig;","receive_only:false;","trx_count:1;","channels_count:2;","vfo_limits:10000,60000000;","if_limits:-96000,96000;","modulations_list:LSB,USB,CW,AM,NFM,DIGU,DIGL;","iq_samplerate:192000;","dds:0,14200000;","vfo:0,0,14200000;","if:0,0,0;","modulation:0,USB;","trx:0,false;","drive:0,10;","start;","ready;"]: await ws.send(l)
  async def iq():
    n=0;N=3840;rng=np.random.default_rng(1)
    while True:
      k=np.arange(n,n+N);n+=N
      z=0.05*np.exp(2j*np.pi*1000*k/R)+(rng.normal(size=N)+1j*rng.normal(size=N))*1e-4
      a=np.empty(2*N,'<f4');a[::2]=z.real;a[1::2]=z.imag
      hd=[0]*16;hd[1]=R;hd[2]=3;hd[5]=2*N;hd[7]=2
      if not keyed: await ws.send(struct.pack('<16I',*hd)+a.tobytes())
      await asyncio.sleep(max(0,t0i+n/R-time.time()))
  t0i=time.time(); task=asyncio.create_task(iq())
  async def chrono():
    while True:
      if keyed:
        hd=[0]*16;hd[1]=48000;hd[2]=3;hd[5]=960*2;hd[6]=3;hd[7]=2
        await ws.send(struct.pack('<16I',*hd))
      await asyncio.sleep(0.02)
  task2=asyncio.create_task(chrono())
  try:
    async for m in ws:
      if isinstance(m,bytes):
        ty=struct.unpack_from('<I',m,24)[0]
        if ty==2: heard.append(np.frombuffer(m[64:],'<f4')[::2])
        continue
      for c in m.lower().split(';'):
        if not c: continue
        if c.startswith('trx:'):
          on=',true' in c
          if on!=keyed:
            keyed=on; 
            if on: heard.clear(); log("RIG KEYED")
            else:
              x=np.concatenate(heard) if heard else np.zeros(1); act=np.abs(x)>1e-3
              f=np.fft.rfft(x*np.hanning(len(x))); pk=np.argmax(np.abs(f))*48000/len(x)
              log(f"RIG UNKEYED audio={len(x)/48000:.2f}s active={act.mean()*len(x)/48000:.2f}s peak={np.abs(x).max():.3f} tone={pk:.0f}Hz")
        await ws.send(c+';')
  finally: task.cancel();task2.cancel();log("rig client gone")
async def main():
  async with websockets.serve(h,'127.0.0.1',50091,max_size=None): await asyncio.Future()
asyncio.run(main())
