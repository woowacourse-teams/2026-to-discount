// 서울 날짜(YYYY-MM-DD). 할인 만료와 그래프 날짜 축이 같은 판정을 쓰도록 한 곳에 둔다.
// recharts를 부르지 않는다(App이 첫 화면 묶음에서 읽는다).
export const seoulDate = (now = new Date()) => now.toLocaleDateString('sv-SE', { timeZone: 'Asia/Seoul' })
