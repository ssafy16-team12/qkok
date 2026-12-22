// 경품에 별도 이미지 분류가 없어 이름으로 장식만 고른다. 실제 쿠폰은 당첨자 본인만 연다.
export function prizeArt(name) {
  if (/커피|아메리카노|라떼|카페|스타벅스|coffee/i.test(name)) return 'coffee'
  if (/배달|요기요|배민/.test(name)) return 'delivery'
  if (/치킨|닭/.test(name)) return 'chicken'
  if (/편의점|삼각김밥|GS25|CU\b/i.test(name)) return 'store'
  return 'gift'
}
