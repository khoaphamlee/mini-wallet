import { Navigate, Outlet, Route, Routes } from 'react-router'
import { useLoggedIn } from './api/session'
import { HistoryPage } from './pages/HistoryPage'
import { HomePage } from './pages/HomePage'
import { LoginPage } from './pages/LoginPage'
import { PinPage } from './pages/PinPage'
import { RegisterPage } from './pages/RegisterPage'
import { TopupPage } from './pages/TopupPage'
import { TransferPage } from './pages/TransferPage'

/**
 * Sends the user to the right side when they log in or out. This is only for convenience: the data is
 * protected by the backend, which checks the token on every request.
 */
function Only({ when, otherwise }: { when: boolean; otherwise: string }) {
  return when ? <Outlet /> : <Navigate to={otherwise} replace />
}

export function App() {
  const loggedIn = useLoggedIn()
  return (
    <Routes>
      <Route element={<Only when={loggedIn} otherwise="/login" />}>
        <Route path="/" element={<HomePage />} />
        <Route path="/history" element={<HistoryPage />} />
        <Route path="/pin" element={<PinPage />} />
        <Route path="/topup" element={<TopupPage />} />
        <Route path="/transfer" element={<TransferPage />} />
      </Route>
      <Route element={<Only when={!loggedIn} otherwise="/" />}>
        <Route path="/login" element={<LoginPage />} />
        <Route path="/register" element={<RegisterPage />} />
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  )
}
