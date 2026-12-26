package main

import (
	"context"
	"encoding/json"
	"fmt"
	"sync"
	"time"

	"core/filternet"
)

type startNetworkDiagParams struct {
	Region             string `json:"region"`
	RegionConfigJSON   string `json:"regionConfigJson"`
	Lang               string `json:"lang"`
	OutputHTMLPath     string `json:"outputHtmlPath"`
	CacheDir           string `json:"cacheDir"`
	LocalDNS           string `json:"localDns"`
	LocalGateway       string `json:"localGateway"`
	RedactIP           bool   `json:"redactIp"`
	Quick              bool   `json:"quick"`
	SkipSpeedtest      bool   `json:"skipSpeedtest"`
	UseSocketProtector bool   `json:"useSocketProtector"`
}

type preFlightParams struct {
	LocalDNS           string `json:"localDns"`
	LocalGateway       string `json:"localGateway"`
	UseSocketProtector bool   `json:"useSocketProtector"`
}

type diagSnapshot struct {
	RunID      int64                       `json:"runId"`
	Running    bool                        `json:"running"`
	Done       bool                        `json:"done"`
	Stage      string                      `json:"stage"`
	Percent    int                         `json:"percent"`
	Detail     string                      `json:"detail"`
	Error      string                      `json:"error,omitempty"`
	HTMLPath   string                      `json:"htmlPath,omitempty"`
	Summary    *filternet.DiagnosisSummary `json:"summary,omitempty"`
	ReportJSON string                      `json:"reportJson,omitempty"`
}

var (
	diagMu     sync.Mutex
	diagSeq    int64
	diagCancel context.CancelFunc
	diagState  diagSnapshot
)

func handleStartNetworkDiag(call *MethodCall, response MethodResponse) {
	var params startNetworkDiagParams
	if !decodeMethodArguments(call, response, &params) {
		return
	}

	diagMu.Lock()
	if diagCancel != nil {
		diagCancel()
		diagCancel = nil
	}
	diagSeq++
	runID := diagSeq
	timeout := 95 * time.Second
	if params.Quick || params.SkipSpeedtest {
		timeout = 45 * time.Second
	}
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	diagCancel = cancel
	diagState = diagSnapshot{
		RunID:   runID,
		Running: true,
		Done:    false,
		Stage:   "starting",
		Percent: 0,
		Detail:  "Initializing network diagnostics",
	}
	diagMu.Unlock()

	go func() {
		defer cancel()
		opts := filternet.Options{
			OutputHTMLPath:           params.OutputHTMLPath,
			WriteHTML:                params.OutputHTMLPath != "",
			Lang:                     params.Lang,
			Region:                   params.Region,
			CacheDir:                 params.CacheDir,
			LocalDNS:                 params.LocalDNS,
			LocalGateway:             params.LocalGateway,
			DisableRemoteRegionFetch: true,
			RedactIP:                 params.RedactIP,
			Quick:                    params.Quick,
			SkipSpeedtest:            params.SkipSpeedtest,
			SocketProtector:          diagSocketProtector(params.UseSocketProtector),
			OnProgress: func(p filternet.Progress) {
				diagMu.Lock()
				if diagState.RunID == runID && diagState.Running {
					diagState.Stage = p.Stage
					diagState.Percent = p.Percent
					diagState.Detail = p.Detail
				}
				diagMu.Unlock()
			},
		}
		if params.RegionConfigJSON != "" {
			opts.RegionConfigJSON = []byte(params.RegionConfigJSON)
		}

		rep, err := filternet.Run(ctx, opts)

		diagMu.Lock()
		defer diagMu.Unlock()
		if diagState.RunID != runID {
			return
		}
		diagCancel = nil
		diagState.Running = false
		diagState.Done = true
		if err != nil {
			diagState.Stage = "error"
			diagState.Error = err.Error()
			return
		}
		diagState.Stage = "done"
		diagState.Percent = 100
		diagState.Detail = "Diagnostics complete"
		if rep != nil {
			diagState.HTMLPath = rep.HTMLPath
			sumCopy := rep.Summary
			diagState.Summary = &sumCopy
			if raw, mErr := json.Marshal(rep); mErr == nil {
				diagState.ReportJSON = string(raw)
			}
		}
	}()

	response.success(map[string]any{"runId": runID})
}

func handlePollNetworkDiag(_ *MethodCall, response MethodResponse) {
	diagMu.Lock()
	snap := diagState
	diagMu.Unlock()
	response.success(snap)
}

func handleCancelNetworkDiag(_ *MethodCall, response MethodResponse) {
	diagMu.Lock()
	if diagCancel != nil {
		diagCancel()
		diagCancel = nil
	}
	diagState.Running = false
	diagState.Done = true
	diagState.Stage = "cancelled"
	diagState.Error = "cancelled"
	diagMu.Unlock()
	response.success(true)
}

func handleRunNetworkPreFlight(call *MethodCall, response MethodResponse) {
	var params preFlightParams
	if len(call.Arguments) > 0 && string(call.Arguments) != "null" {
		if err := call.decodeArguments(&params); err != nil {
			response.failure("invalid_arguments", fmt.Sprintf("invalid arguments for runNetworkPreFlight: %v", err), nil)
			return
		}
	}
	ctx, cancel := context.WithTimeout(context.Background(), 6*time.Second)
	defer cancel()
	res, err := filternet.RunPreFlight(ctx, filternet.Options{
		LocalDNS:                 params.LocalDNS,
		LocalGateway:             params.LocalGateway,
		DisableRemoteRegionFetch: true,
		RedactIP:                 true,
		SocketProtector:          diagSocketProtector(params.UseSocketProtector),
	})
	if err != nil {
		response.failure("preflight_error", err.Error(), nil)
		return
	}
	response.success(res)
}
