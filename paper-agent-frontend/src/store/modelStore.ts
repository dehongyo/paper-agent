import { create } from 'zustand';
import { activateModelProfile, getModelConfig } from '../api/client';
import type { ModelConfigResponse } from '../types';

interface ModelSettingsState {
  config: ModelConfigResponse | null;
  isModalOpen: boolean;
  openInCreateMode: boolean;
  isLoading: boolean;
  switchingProfileId: string | null;
  openModal: (createNew?: boolean) => void;
  closeModal: () => void;
  fetchConfig: () => Promise<void>;
  setConfig: (config: ModelConfigResponse) => void;
  activateProfile: (profileId: string) => Promise<void>;
}

export const useModelStore = create<ModelSettingsState>((set) => ({
  config: null,
  isModalOpen: false,
  openInCreateMode: false,
  isLoading: false,
  switchingProfileId: null,

  openModal: (createNew = false) => set({ isModalOpen: true, openInCreateMode: createNew }),
  closeModal: () => set({ isModalOpen: false, openInCreateMode: false }),

  fetchConfig: async () => {
    set({ isLoading: true });
    try {
      const config = await getModelConfig();
      set({ config });
    } catch {
      // Backend might not be reachable yet on initial load
    } finally {
      set({ isLoading: false });
    }
  },

  setConfig: (config) => set({ config }),

  activateProfile: async (profileId: string) => {
    set({ switchingProfileId: profileId });
    try {
      const updated = await activateModelProfile(profileId);
      set({ config: updated });
    } finally {
      set({ switchingProfileId: null });
    }
  },
}));
