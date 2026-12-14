export interface Point {
  x: number;
  y: number;
}

class CalibrationCacheImpl {
  cachedScreenWidth = 0;
  cachedScreenHeight = 0;
  startButton: Point | null = null;
  verifyButton: Point | null = null;
  nextTaskButton: Point | null = null;
  profileLink: Point | null = null;
  followButton: Point | null = null;
  cacheHitCount = 0;

  ensureScreenSize(screenWidth: number, screenHeight: number): void {
    if (screenWidth <= 0 || screenHeight <= 0) return;
    if (this.cachedScreenWidth !== screenWidth || this.cachedScreenHeight !== screenHeight) {
      this.startButton = null;
      this.verifyButton = null;
      this.nextTaskButton = null;
      this.profileLink = null;
      this.followButton = null;
      this.cachedScreenWidth = screenWidth;
      this.cachedScreenHeight = screenHeight;
    }
  }

  recordStart(
    x: number,
    y: number,
    screenWidth = this.cachedScreenWidth,
    screenHeight = this.cachedScreenHeight,
  ): void {
    this.ensureScreenSize(screenWidth, screenHeight);
    this.startButton = { x, y };
  }

  recordVerify(
    x: number,
    y: number,
    screenWidth = this.cachedScreenWidth,
    screenHeight = this.cachedScreenHeight,
  ): void {
    this.ensureScreenSize(screenWidth, screenHeight);
    this.verifyButton = { x, y };
  }

  recordNextTask(
    x: number,
    y: number,
    screenWidth = this.cachedScreenWidth,
    screenHeight = this.cachedScreenHeight,
  ): void {
    this.ensureScreenSize(screenWidth, screenHeight);
    this.nextTaskButton = { x, y };
  }

  recordProfileLink(
    x: number,
    y: number,
    screenWidth = this.cachedScreenWidth,
    screenHeight = this.cachedScreenHeight,
  ): void {
    this.ensureScreenSize(screenWidth, screenHeight);
    this.profileLink = { x, y };
  }

  recordFollow(
    x: number,
    y: number,
    screenWidth = this.cachedScreenWidth,
    screenHeight = this.cachedScreenHeight,
  ): void {
    this.ensureScreenSize(screenWidth, screenHeight);
    this.followButton = { x, y };
  }

  recordCacheHit(): void {
    this.cacheHitCount += 1;
  }

  matchesOrangeBand(
    cachedPoint: Point | null,
    orangeBandCenterY: number,
    screenHeight = 2400,
  ): boolean {
    if (!cachedPoint) return false;
    const tolerance = Math.max(32, Math.trunc(screenHeight * 0.028));
    return Math.abs(cachedPoint.y - orangeBandCenterY) <= tolerance;
  }

  clear(): void {
    this.cachedScreenWidth = 0;
    this.cachedScreenHeight = 0;
    this.startButton = null;
    this.verifyButton = null;
    this.nextTaskButton = null;
    this.profileLink = null;
    this.followButton = null;
    this.cacheHitCount = 0;
  }
}

export const CalibrationCache = new CalibrationCacheImpl();
