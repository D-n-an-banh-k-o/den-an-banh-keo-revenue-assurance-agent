export type AuthRole = 'OWNER' | 'ACCOUNTANT' | 'CHECKER';

export interface AuthUser {
  userId: string;
  username: string;
  displayName: string;
  merchantId: string;
  role: AuthRole;
}

export interface AuthTokenResponse {
  accessToken: string;
  tokenType: string;
  expiresInSeconds: number;
  user: AuthUser;
}

export interface LoginPayload {
  username: string;
  password: string;
}

export interface RegisterPayload {
  username: string;
  password: string;
  displayName: string;
  merchantId: string;
  role: AuthRole;
  inviteCode: string;
}
