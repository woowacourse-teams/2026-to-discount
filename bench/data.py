# 운영 브랜드 이름과 오퍼 수(2027-01-02 02:13 응답)로 고정 시험 데이터를 만든다. 오퍼 내용은 저장소 시험 데이터를 되풀이한다.
import json,copy,sys
W=sys.argv[1]
B=json.load(open(f'{W}/scripts/dev/fixtures/brands.json')); N=json.load(open(f'{W}/scripts/dev/fixtures/banners.json'))
names="피자헛|토핑몬스터피자TMPPIZZA|유로코피자|미친피자|반올림피자|도미노피자|이마트24|청년피자|빽보이피자|호식이두마리치킨|잠바주스|미스터피자|움버거앤윙스|BBQ|또래오래|아메리칸피자|CU|꾸브라꼬숯불치킨|노모어피자|페리카나|bhc|기영이숯불두마리치킨|치킨플러스|7번가피자|치킨매니아|맘스터치피자앤치킨|보스피자|상상오리|피자알볼로|세븐일레븐|푸라닭|큰맘할매순대국|뚜레쥬르|배스킨라빈스|자담치킨|멕시카나|두찜|부어치킨|바른치킨|땅땅치킨|오븐마루치킨|파파존스|왓더버거|훌랄라참숯바베큐치킨|매드포갈릭|처갓집양념치킨|요편의점|밥풀릭스|고피자|프랭크버거|큰손닭강정|동근이숯불두마리치킨|백억커피|던킨|네네치킨|파파이스|버거킹|육회야문연어|호치킨|슈퍼크리스피|벤슨 아이스크림|홈플러스 익스프레스|메가MGC커피|청년치킨|디디치킨|해두리치킨|떡참|아라치치킨|빽보이피자 오구샌|영커피|파리바게뜨|광안천지식당|보끔당|칠봉통닭|본스치킨|미스터보쌈|진교동찜닭|순살몬스터|티바두마리치킨|또봉이통닭|아구듬뿍&알곤마니|일미리금계찜닭|강다짐 삼각김밥|이마트에브리데이|한솥도시락|치킨인류|반찬가게 슈퍼키친|커피앳웍스|파스쿠찌|쉐이크쉑|버거리|GS더프레시|GS25|트리플에이커피|팀홀튼".split('|')
cnt=[int(x) for x in "4,2,2,1,2,4,2,4,2,2,2,2,2,2,3,1,2,3,2,1,4,3,4,3,1,3,1,1,2,2,3,2,3,2,4,2,2,1,1,1,3,1,2,3,2,2,1,2,1,1,1,1,1,3,3,1,2,1,2,2,1,1,1,1,2,1,2,2,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,2,1,2,1,1,1,1,3,1,1".split(',')]
assert len(names)==len(cnt)==95
off=[o for b in B for o in b['offers'] if not o.get('soldOut')]
seen={};k=0;out=[]
for i,(n,c) in enumerate(zip(names,cnt)):
    b=copy.deepcopy(B[i%len(B)]); os=[];pl=set();t=0
    while len(os)<c and t<400:
        o=off[k%len(off)];k+=1;t+=1
        if o['platform'] in pl: continue
        pl.add(o['platform']);o=copy.deepcopy(o)
        for key in('expiresAt',):
            if o.get(key):o[key]='2027-01-31'
        for x in o.get('tiers') or []:
            if x.get('expiresAt'):x['expiresAt']='2027-01-31'
        o['capturedAt']='2027-01-02T00:30:00+09:00';os.append(o)
    b.update(name=n,shortName=None,offers=os,popularity=95-i,popularityToday=max(0,20-i));
    b['maxConfirmedAmount']=max([o['amount'] or 0 for o in os]); out.append(b)
bn=[]
for i,(n,p) in enumerate([("꾸브라꼬숯불치킨","baemin"),("빽보이피자","baemin"),("노모어피자","coupangeats"),("GS25","coupangeats"),("BBQ","coupangeats"),("페리카나","coupangeats"),("푸라닭","coupangeats"),("던킨","coupangeats")]):
    b=copy.deepcopy(N[1]); b.update(id=f'b{i}-{n}',brand=n,platform=p,startsAt='2027-01-01T00:00:00',endsAt='2027-01-31T23:59:59',period='~1/31',priority=i+1); bn.append(b)
json.dump(out,open('brands.json','w'),ensure_ascii=False); json.dump(bn,open('banners.json','w'),ensure_ascii=False); print(len(out),sum(len(b['offers']) for b in out),sum(cnt),len(bn))
