// マイクの音を0.49秒ずつまとめて渡す。
class Capture extends AudioWorkletProcessor {
  constructor() {
    super();
    this.buf = new Float32Array(7800);
    this.n = 0;
  }

  process(inputs) {
    const x = inputs[0][0];
    if (x) {
      for (const v of x) {
        this.buf[this.n++] = v;
        if (this.n === this.buf.length) {
          this.port.postMessage(this.buf.slice());
          this.n = 0;
        }
      }
    }
    return true;
  }
}
registerProcessor('capture', Capture);
