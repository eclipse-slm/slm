import {markRaw, toRaw} from 'vue'
import cloneDeep from 'lodash/cloneDeep'

/**
 * Shared data flow of the service offering version wizard steps.
 *
 * The parent page owns the service offering version and passes it as prop `serviceOfferingVersion`. Each step
 * edits a local deep copy (`localVersion`) and emits every change as `update:serviceOfferingVersion` with a new
 * copy, which the parent assigns (`v-model:service-offering-version`). When the parent passes a version that was
 * not emitted by this step (e.g. changed by another step), the local copy is replaced by a copy of it.
 *
 * Files (e.g. the Codesys application) are kept by reference by cloneDeep, so they survive the copies.
 */
function cloneVersion (version) {
  return version == null ? version : cloneDeep(toRaw(version))
}

export default {
  emits: ['update:serviceOfferingVersion'],
  data () {
    return {
      localVersion: cloneVersion(this.serviceOfferingVersion),
      versionSync: markRaw({ emitted: new WeakSet(), skipNextEmit: false }),
    }
  },
  watch: {
    serviceOfferingVersion (newVersion) {
      if (newVersion != null && this.versionSync.emitted.has(toRaw(newVersion))) {
        return
      }
      this.versionSync.skipNextEmit = true
      this.localVersion = cloneVersion(newVersion)
    },
    localVersion: {
      deep: true,
      handler () {
        if (this.versionSync.skipNextEmit) {
          this.versionSync.skipNextEmit = false
          return
        }
        this.emitVersionUpdate()
      },
    },
  },
  methods: {
    /**
     * Emits the current local version to the parent. Called by the deep watcher and synchronously before a step
     * emits `step-completed` / `step-canceled`, so the parent always works with the latest state.
     */
    emitVersionUpdate () {
      const version = cloneVersion(this.localVersion)
      if (version != null) {
        this.versionSync.emitted.add(version)
      }
      this.$emit('update:serviceOfferingVersion', version)
    },
  },
}
