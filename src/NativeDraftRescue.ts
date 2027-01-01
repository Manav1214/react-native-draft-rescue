import { TurboModuleRegistry, type TurboModule } from 'react-native';
import type { UnsafeObject } from 'react-native/Libraries/Types/CodegenTypes';

export interface Spec extends TurboModule {
  save(
    key: string,
    values: string,
    version: number,
    keepForMs: number
  ): Promise<void>;
  load(key: string, version: number): Promise<UnsafeObject | null>;
  waitingPhotos(key: string): Promise<UnsafeObject[]>;
  list(): Promise<UnsafeObject[]>;
  openPhoto(
    key: string,
    field: string,
    source: string
  ): Promise<UnsafeObject | null>;
  confirmPhotos(key: string, ids: string[]): Promise<void>;
  deletePhotos(key: string, uris: string[]): Promise<void>;
  clear(key: string): Promise<void>;
  clearAll(): Promise<void>;
}

export default TurboModuleRegistry.get<Spec>('DraftRescue');
