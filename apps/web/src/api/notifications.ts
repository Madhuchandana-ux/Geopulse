import { apiRequest } from './client';
import type { NotificationItem, PageResponse } from '../types/api';

export const notificationsApi = {
  list(unreadOnly = false, page = 0, size = 15): Promise<PageResponse<NotificationItem>> {
    return apiRequest<PageResponse<NotificationItem>>(
      `/notifications?unreadOnly=${unreadOnly}&page=${page}&size=${size}`
    );
  },

  unreadCount(): Promise<{ unreadCount: number }> {
    return apiRequest<{ unreadCount: number }>('/notifications/unread-count');
  },

  markAsRead(notificationId: string): Promise<NotificationItem> {
    return apiRequest<NotificationItem>(`/notifications/${notificationId}/read`, {
      method: 'PATCH',
    });
  },

  markAllAsRead(): Promise<{ updated: number }> {
    return apiRequest<{ updated: number }>('/notifications/read-all', {
      method: 'POST',
    });
  },
};
