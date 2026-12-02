export interface UserLoginDTO {
  username: string
  password: string
}

export type UserRegisterDTO = UserLoginDTO

export interface UserLoginVO {
  token: string
  userId: number
  username: string
}
