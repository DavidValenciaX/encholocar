import type { Job, Provider } from "../src/chain";
import type { Bucket } from "../src/images";

export const PNG = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3]);
export const JPEG = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 9, 9]);
export const pngWith = (marker: number) => new Uint8Array([...PNG, marker]);

/** R2 en memoria: guarda lo que se le escribe y cuenta lecturas y escrituras. */
export class FakeBucket implements Bucket {
  readonly objects = new Map<string, { bytes: Uint8Array; contentType?: string }>();
  puts = 0;
  failPuts = false;

  async get(key: string) {
    const o = this.objects.get(key);
    if (!o) return null;
    return {
      arrayBuffer: async () => o.bytes.slice().buffer as ArrayBuffer,
      httpMetadata: { contentType: o.contentType },
    };
  }

  async put(key: string, value: Uint8Array, options?: { httpMetadata?: { contentType?: string } }) {
    if (this.failPuts) throw new Error("R2 no disponible");
    this.puts++;
    this.objects.set(key, { bytes: value, contentType: options?.httpMetadata?.contentType });
    return {};
  }
}

/** Modelo falso: devuelve lo que diga [answer] y apunta cada petición. */
export class FakeProvider implements Provider {
  readonly jobs: Job[] = [];
  constructor(
    readonly name: string,
    private readonly answer: (job: Job) => Promise<Uint8Array> | Uint8Array,
    readonly key = "clave_falsa",
  ) {}

  async request(job: Job) {
    this.jobs.push(job);
    return this.answer(job);
  }
}

/** Promesa que se resuelve cuando el test quiere, para simular generaciones simultáneas. */
export function gate<T>() {
  let open!: (value: T) => void;
  const promise = new Promise<T>((r) => (open = r));
  return { promise, open };
}
