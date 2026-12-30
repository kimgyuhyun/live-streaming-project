import { createBrowserRouter } from 'react-router'
import AccountLayout from './layouts/AccountLayout.tsx'
import RootLayout from './layouts/RootLayout.tsx'
import StudioLayout from './layouts/StudioLayout.tsx'
import CategoriesPage from './pages/CategoriesPage.tsx'
import ChannelManagePage from './pages/ChannelManagePage.tsx'
import VideoPage from './pages/VideoPage.tsx'
import ChannelPage from './pages/ChannelPage.tsx'
import FollowingPage from './pages/FollowingPage.tsx'
import HomePage from './pages/HomePage.tsx'
import LivesPage from './pages/LivesPage.tsx'
import LoginPage from './pages/LoginPage.tsx'
import MyChannelPage from './pages/MyChannelPage.tsx'
import CommunityPage from './pages/CommunityPage.tsx'
import CommunityPostPage from './pages/CommunityPostPage.tsx'
import MyPage from './pages/MyPage.tsx'
import MyPointsPage from './pages/MyPointsPage.tsx'
import NotFoundPage from './pages/NotFoundPage.tsx'
import OverlayChatPage from './pages/OverlayChatPage.tsx'
import OverlayDonationsPage from './pages/OverlayDonationsPage.tsx'
import OverlayTtsPage from './pages/OverlayTtsPage.tsx'
import SearchPage from './pages/SearchPage.tsx'
import SignUpPage from './pages/SignUpPage.tsx'
import SocialSignUpPage from './pages/SocialSignUpPage.tsx'
import StudioAlertsPage from './pages/StudioAlertsPage.tsx'
import StudioBroadcastPage from './pages/StudioBroadcastPage.tsx'
import StudioDashboardPage from './pages/StudioDashboardPage.tsx'
import StudioDonationsPage from './pages/StudioDonationsPage.tsx'
import StudioFollowersPage from './pages/StudioFollowersPage.tsx'
import StudioLiveAnalyticsPage from './pages/StudioLiveAnalyticsPage.tsx'
import StudioObsGuidePage from './pages/StudioObsGuidePage.tsx'
import StudioRestrictionsPage from './pages/StudioRestrictionsPage.tsx'
import StudioSettingsPage from './pages/StudioSettingsPage.tsx'
import StudioSettlementsPage from './pages/StudioSettlementsPage.tsx'
import StudioVideosPage from './pages/StudioVideosPage.tsx'
import WatchHistoryPage from './pages/WatchHistoryPage.tsx'

export const router = createBrowserRouter([
  {
    element: <RootLayout />,
    children: [
      { index: true, element: <HomePage /> },
      { path: 'lives', element: <LivesPage /> },
      { path: 'categories', element: <CategoriesPage /> },
      { path: 'search', element: <SearchPage /> },
      { path: 'signup', element: <SignUpPage /> },
      { path: 'signup/social', element: <SocialSignUpPage /> },
      { path: 'login', element: <LoginPage /> },
      { path: 'me', element: <MyChannelPage /> },
      { path: 'me/manage', element: <ChannelManagePage /> },
      // 사이드바 "팔로잉"(#38). 내 계정 메뉴의 /me/following과 같은 화면
      { path: 'following', element: <FollowingPage /> },
      // 내 계정 화면: 사이트 사이드바 대신 왼쪽 내 계정 메뉴(AccountLayout)
      {
        element: <AccountLayout />,
        handle: { hideSidebar: true },
        children: [
          { path: 'me/profile', element: <MyPage /> },
          { path: 'me/points', element: <MyPointsPage /> },
          { path: 'me/history', element: <WatchHistoryPage /> },
          { path: 'me/following', element: <FollowingPage /> },
        ],
      },
      // flush: 메인 칸의 안쪽 여백 없이 너비·높이를 다 쓰는 화면(RootLayout이 읽는다)
      { path: 'videos/:videoId', element: <VideoPage /> },
      { path: 'channels/:channelId', element: <ChannelPage />, handle: { flush: true } },
      { path: 'channels/:channelId/community', element: <CommunityPage /> },
      { path: 'posts/:id', element: <CommunityPostPage /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
  // 스튜디오는 사이트와 다른 헤더·사이드바를 쓴다
  {
    path: 'studio',
    element: <StudioLayout />,
    children: [
      { index: true, element: <StudioDashboardPage /> },
      { path: 'broadcast/live', element: <StudioBroadcastPage /> },
      { path: 'broadcast/settings', element: <StudioSettingsPage /> },
      { path: 'broadcast/alerts', element: <StudioAlertsPage /> },
      { path: 'analytics/live', element: <StudioLiveAnalyticsPage /> },
      { path: 'viewers/followers', element: <StudioFollowersPage /> },
      { path: 'viewers/restrictions', element: <StudioRestrictionsPage /> },
      { path: 'content/videos', element: <StudioVideosPage /> },
      { path: 'revenue/donations', element: <StudioDonationsPage /> },
      { path: 'revenue/settlements', element: <StudioSettlementsPage /> },
      { path: 'guide/obs', element: <StudioObsGuidePage /> },
    ],
  },
  // OBS 브라우저 소스로 방송 화면에 얹는 페이지(스튜디오 > 방송 관리 > 알림). 헤더·사이드바 없이 투명 바탕
  { path: 'overlay/:channelId/chat', element: <OverlayChatPage /> },
  { path: 'overlay/:channelId/donations', element: <OverlayDonationsPage /> },
  { path: 'overlay/:channelId/tts', element: <OverlayTtsPage /> },
])
