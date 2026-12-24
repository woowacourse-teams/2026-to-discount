import { Component } from 'react'
import { reportError } from '../../telemetry.js'
import { chartErrorKind } from './loadPriceChart.js'

// 할인 기록 그래프 칸의 오류 경계(#543). 그래프 조각(recharts)을 받다 실패하거나 그리다 터지면 그 칸에만 다시 시도 버튼을 보인다. 시트 나머지는 그대로다.
// 최상위 ErrorBoundary는 새로고침으로 풀어서 못 쓴다. 다시 시도는 부르는 쪽이 attempt를 올려 새 lazy와 새 경계를 만든다(key).
// 문구는 후보다(#543 열린 질문): 사용자가 정한다.
export default class ChartBoundary extends Component {
  state = { failed: false }

  static getDerivedStateFromError() {
    return { failed: true }
  }

  // 이 경계가 잡은 오류는 최상위 ErrorBoundary까지 안 올라가고 window error로도 안 간다. 그래서 여기서 client_error로 남긴다(#550 리뷰).
  // kind: 받기 실패는 chart_load, 렌더 오류는 chart_render.
  componentDidCatch(error, info) {
    reportError(chartErrorKind(error), error, info?.componentStack)
  }

  render() {
    if (!this.state.failed) return this.props.children
    return (
      <figure className="v2-hist">
        <div className="load-error" role="alert">
          <p className="load-error__title">그래프를 불러오지 못했어요</p>
          <button type="button" className="load-error__retry" onClick={this.props.onRetry}>다시 시도</button>
        </div>
      </figure>
    )
  }
}
