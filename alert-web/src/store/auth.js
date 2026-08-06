import { defineStore } from 'pinia'
import request from '../utils/request'

export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: localStorage.getItem('sec_token') || '',
    user: JSON.parse(localStorage.getItem('sec_user') || 'null')
  }),
  actions: {
    async login(form) {
      const data = await request.post('/auth/login', form)
      this.token = data.token
      this.user = data.user
      localStorage.setItem('sec_token', data.token)
      localStorage.setItem('sec_user', JSON.stringify(data.user))
    },
    logout() {
      this.token = ''
      this.user = null
      localStorage.removeItem('sec_token')
      localStorage.removeItem('sec_user')
    }
  }
})
