package com.livestream.broadcast;

// 카테고리가 있는 진행 중 방송 하나(#165). sortOrder는 카테고리 목록의 정해진 순서
record LiveCategoryRow(long broadcastId, long categoryId, String categoryName, int sortOrder) {
}
