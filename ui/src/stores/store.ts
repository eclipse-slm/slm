import axios from 'axios'
import type {RawAxiosRequestHeaders} from 'axios'
import {defineStore} from "pinia";

interface StoreState{
  drawer: null | boolean,
  // Never filled: loadInstances resets it and getInstance does not store anything
  allInstances: unknown[],
  Header: RawAxiosRequestHeaders | null,
  applicationUrl: string
}

export const useStore = defineStore('store', {
  persist: true,
  state:():StoreState => ({
    drawer: null,
    allInstances: [],
    Header: null,
    applicationUrl: ''
  }),
  actions: {
    async loadInstances () {
      this.allInstances = [];
      const allInstances = await axios.get('http://localhost:9090/devices/service-instances',
          { headers: this.Header })
      for (let i = 0; i < allInstances.data.length; i++) {
        const id = allInstances.data[i]
        const instanceURL = `${this.applicationUrl}instance/${id}`
        await this.getInstance(instanceURL)
      }
    },

    // All sites
    async getInstance (instanceURL) {
      await axios.get(instanceURL)
      console.log(instanceURL)

      await this.onlineStatus(instanceURL)
      // context.commit('SET_ONLINE_STATUS', { appName, onlineStatus })
    },
    async onlineStatus (url) {
      let onlineDevice = false
      await axios({
        method: 'get',
        url: url,
        headers: this.Header,
      }).then(function (response) {
        if (response.status === 200) {
          onlineDevice = true
        }
      }).catch(error => {
        console.log(error)
      })
      return onlineDevice
    },
  },
});
