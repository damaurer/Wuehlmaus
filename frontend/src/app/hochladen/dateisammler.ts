/** @param pfad bei ganzen Ordnern samt den Ordnern, sonst nur der Name */
export interface Fund {
  readonly pfad: string;
  /** Fehlt, wenn der Browser sie nicht lesen kann. */
  readonly datei?: File;
}

/** Was ein Auswahlfeld liefert. */
export function ausFeld(dateien: FileList | null): Fund[] {
  return [...(dateien ?? [])].map((datei) => ({
    pfad: datei.webkitRelativePath || datei.name,
    datei,
  }));
}

/** Ob Dateien ins Fenster gezogen werden und nicht etwa markierter Text. */
export function enthaeltDateien(gezogen: DataTransfer | null): gezogen is DataTransfer {
  return gezogen?.types.some((art) => art.toLowerCase() === 'files') ?? false;
}

/** Alles, was losgelassen wurde, auch aus Ordnern und deren Unterordnern. */
export async function ausFenster(gezogen: DataTransfer): Promise<Fund[]> {
  // Nach dem ersten `await` ist die Liste leer.
  const oben = [...gezogen.items]
    .filter(({ kind }) => kind === 'file')
    .map((teil) => ({ eintrag: teil.webkitGetAsEntry(), datei: teil.getAsFile() }));
  const funde: Fund[] = [];
  for (const { eintrag, datei } of oben) {
    if (eintrag?.isDirectory) {
      await durchsuche(eintrag as FileSystemDirectoryEntry, funde);
    } else if (datei) {
      funde.push({ pfad: datei.name, datei });
    }
  }
  return funde;
}

async function durchsuche(ordner: FileSystemDirectoryEntry, funde: Fund[]) {
  const leser = ordner.createReader();
  try {
    // Der Browser liefert höchstens 100 auf einmal und am Ende nichts mehr.
    let teil: FileSystemEntry[];
    do {
      teil = await new Promise((da, fehler) => leser.readEntries(da, fehler));
      for (const eintrag of teil) {
        if (eintrag.isDirectory) {
          await durchsuche(eintrag as FileSystemDirectoryEntry, funde);
        } else {
          funde.push({
            pfad: pfad(eintrag),
            datei: await alsDatei(eintrag as FileSystemFileEntry),
          });
        }
      }
    } while (teil.length);
  } catch {
    funde.push({ pfad: pfad(ordner) });
  }
}

const pfad = ({ fullPath }: FileSystemEntry) => fullPath.replace(/^\//, '');

const alsDatei = (eintrag: FileSystemFileEntry) =>
  new Promise<File | undefined>((da) => eintrag.file(da, () => da(undefined)));
