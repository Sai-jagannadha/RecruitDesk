export function grabFrame(video: HTMLVideoElement): string {
  const canvas = document.createElement('canvas')
  canvas.width = Math.min(640, video.videoWidth)
  canvas.height = Math.round((video.videoHeight * canvas.width) / video.videoWidth)
  canvas.getContext('2d')!.drawImage(video, 0, 0, canvas.width, canvas.height)
  return canvas.toDataURL('image/jpeg', 0.85)
}
